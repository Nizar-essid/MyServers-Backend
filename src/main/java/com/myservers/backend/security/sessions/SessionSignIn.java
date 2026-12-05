package com.myservers.backend.security.sessions;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.auth.services.AttemptLimiter;
import com.myservers.backend.security.auth.services.MfaChallengeStore;
import com.myservers.backend.security.auth.tfa.TwoFactorAuthenticationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * The two sign-in steps of the v2 app: password, then the one-time code when two-factor authentication is
 * on. Same rules as the legacy endpoints (they share the attempt limits and the code challenges), with
 * error codes instead of sentences.
 */
@Service
@RequiredArgsConstructor
public class SessionSignIn {

    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MAX_ATTEMPTS = 10;

    private final UserRepository users;
    private final AdminRepository admins;
    private final AuthenticationManager authenticationManager;
    private final AttemptLimiter attemptLimiter;
    private final MfaChallengeStore mfaChallenges;
    private final TwoFactorAuthenticationService tfa;

    /** The account, after the password; when its two-factor authentication is on, a code challenge is opened. */
    public User password(SessionAudience audience, String rawEmail, String password) {
        String email = normalize(rawEmail);
        if (email.isEmpty() || password == null || password.isEmpty()) {
            throw badCredentials();
        }
        if (!attemptLimiter.tryAcquire("login:" + email, MAX_ATTEMPTS, WINDOW)) {
            throw new ApiErrorException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Try again in 15 minutes");
        }
        // The password is checked even when the account is missing or belongs to the other area: the answer
        // then takes the same time, and the timing does not tell which e-mails have an (admin) account.
        Optional<User> account = account(audience, email);
        try {
            authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(email, password));
        } catch (AuthenticationException e) {
            throw badCredentials();
        }
        User user = account.orElseThrow(SessionSignIn::badCredentials);
        requireUsable(user, audience);
        attemptLimiter.reset("login:" + email);
        if (user.isMfaEnabled()) {
            mfaChallenges.open(email);
        }
        return user;
    }

    /** Second step: only right after the password step, with a limited number of wrong codes. */
    public User code(SessionAudience audience, String rawEmail, String code) {
        String email = normalize(rawEmail);
        if (!mfaChallenges.isOpen(email)) {
            throw new ApiErrorException(HttpStatus.UNAUTHORIZED, "MFA_EXPIRED", "Sign in again");
        }
        User user = account(audience, email)
                .orElseThrow(() -> new ApiErrorException(HttpStatus.UNAUTHORIZED, "MFA_EXPIRED", "Sign in again"));
        if (user.getSecret() == null || code == null || tfa.isOtpNotValid(user.getSecret(), code.trim())) {
            mfaChallenges.recordFailure(email);
            throw new ApiErrorException(HttpStatus.UNAUTHORIZED, "INVALID_CODE", "Wrong code");
        }
        mfaChallenges.close(email);
        requireUsable(user, audience);
        return user;
    }

    private Optional<User> account(SessionAudience audience, String email) {
        return audience == SessionAudience.ADMIN ? admins.findByEmail(email).map(User.class::cast) : users.findByEmail(email);
    }

    private static void requireUsable(User user, SessionAudience audience) {
        if (!SignInSessionService.mayUse(user, audience)) {
            throw new ApiErrorException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Account disabled");
        }
    }

    private static ApiErrorException badCredentials() {
        return new ApiErrorException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Wrong e-mail or password");
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
