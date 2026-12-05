package com.myservers.backend.security.auth.services;


import com.myservers.backend.exceptions.ApiRequestException;
import com.myservers.backend.security.auth.dataTypes.AuthenticationRequest;
import com.myservers.backend.security.auth.dataTypes.AuthenticationResponse;
import com.myservers.backend.security.auth.dataTypes.VerificationRequest;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.auth.tfa.TwoFactorAuthenticationService;
import com.myservers.backend.security.config.JwtService;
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
 * Sign-in and two-factor authentication. Passwords are chosen through e-mailed links
 * ({@link com.myservers.backend.security.passwords.PasswordLinks}).
 *
 * <p>Security hotfix notes:</p>
 * <ul>
 *   <li>Public self-registration (which also created an ADMIN account) and the legacy sign-in
 *       endpoints that ignored 2FA were removed.</li>
 *   <li>A one-time code is only accepted after a successful password check
 *       ({@link MfaChallengeStore}), with a limited number of attempts.</li>
 *   <li>Unknown e-mails and wrong passwords get the same answer, so accounts cannot be enumerated.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AuthenticationService {

    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final String INVALID_CREDENTIALS = "Invalid email or password";
    private static final String TOO_MANY_ATTEMPTS = "Too many attempts. Please try again in 15 minutes.";

    private final UserRepository repository;
    private final AdminRepository adminRepository;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final TwoFactorAuthenticationService tfaService;
    private final AttemptLimiter attemptLimiter;
    private final MfaChallengeStore mfaChallenges;

    // ------------------------------------------------------------------------------------------
    // Sign-in
    // ------------------------------------------------------------------------------------------

    /** Customer sign-in ({@code /auth/login_mfa_user}). */
    public AuthenticationResponse loginAdminWith2FAUser(AuthenticationRequest request) {
        String email = normalize(request.getEmail());
        return login(email, request.getPassword(), repository.findByEmail(email));
    }

    /** Administrator sign-in ({@code /auth/login_mfa_admin}). Only ADMIN accounts are accepted. */
    public AuthenticationResponse loginAdminWith2FAAdmin(AuthenticationRequest request) {
        String email = normalize(request.getEmail());
        return login(email, request.getPassword(), adminRepository.findByEmail(email).map(User.class::cast));
    }

    private AuthenticationResponse login(String email, String password, Optional<User> account) {
        if (email.isEmpty() || password == null || password.isEmpty()) {
            throw new ApiRequestException(INVALID_CREDENTIALS, HttpStatus.FORBIDDEN);
        }
        if (!attemptLimiter.tryAcquire("login:" + email, 10, WINDOW)) {
            throw new ApiRequestException(TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS);
        }

        // Password checked first, even for a missing account: same answer time whether the e-mail exists or not.
        try {
            authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(email, password));
        } catch (AuthenticationException e) {
            throw new ApiRequestException(INVALID_CREDENTIALS, HttpStatus.FORBIDDEN);
        }
        User user = account.orElseThrow(() -> new ApiRequestException(INVALID_CREDENTIALS, HttpStatus.FORBIDDEN));
        if (user.getDeletedAt() != null || (user.getRole() == Role.USER && !user.isState())) {
            throw new ApiRequestException("Account disabled. Please contact support.", HttpStatus.FORBIDDEN);
        }
        attemptLimiter.reset("login:" + email);

        if (user.isMfaEnabled()) {
            mfaChallenges.open(email);
            return AuthenticationResponse.builder()
                    .token("")
                    .status(200)
                    .isMfaEnabled(true)
                    .build();
        }

        return AuthenticationResponse.builder()
                .token(jwtService.generateToken(user))
                .isMfaEnabled(false)
                .status(200)
                .build();
    }

    /** Second sign-in step: only valid right after a successful password check. */
    public AuthenticationResponse verifyMfa(VerificationRequest request) {
        String email = normalize(request.getEmail());
        if (!mfaChallenges.isOpen(email)) {
            return AuthenticationResponse.builder()
                    .status(401)
                    .message("Session expired, please sign in again")
                    .build();
        }
        User user = repository.findByEmail(email)
                .orElseThrow(() -> new ApiRequestException(INVALID_CREDENTIALS, HttpStatus.FORBIDDEN));

        if (user.getSecret() == null || tfaService.isOtpNotValid(user.getSecret(), request.getCode())) {
            mfaChallenges.recordFailure(email);
            return AuthenticationResponse.builder()
                    .status(401)
                    .message("invalid code")
                    .build();
        }

        mfaChallenges.close(email);
        return AuthenticationResponse.builder()
                .status(200)
                .token(jwtService.generateToken(user))
                .isMfaEnabled(true)
                .build();
    }

    // ------------------------------------------------------------------------------------------
    // Two-factor enrollment (signed-in account)
    // ------------------------------------------------------------------------------------------

    public AuthenticationResponse GenerateMfaQr(User user) {
        if (user.getSecret() == null || user.getSecret().isEmpty() || !user.isMfaEnabled()) {
            user.setSecret(tfaService.generateNewSecret());
            repository.save(user);
        }
        return AuthenticationResponse.builder()
                .secretImageUri(tfaService.generateQrCodeImageUri(user.getSecret()))
                .isMfaEnabled(user.isMfaEnabled())
                .build();
    }

    /** Confirms the code shown by the authenticator app and turns 2FA on. */
    public AuthenticationResponse confirmMfaEnrollment(User user, String code) {
        if (!attemptLimiter.tryAcquire("mfa-enroll:" + user.getEmail(), 10, WINDOW)) {
            throw new ApiRequestException(TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS);
        }
        if (user.getSecret() == null || tfaService.isOtpNotValid(user.getSecret(), code)) {
            return AuthenticationResponse.builder()
                    .status(401)
                    .message("invalid code")
                    .build();
        }
        attemptLimiter.reset("mfa-enroll:" + user.getEmail());
        if (!user.isMfaEnabled()) {
            user.setMfaEnabled(true);
            repository.save(user);
        }
        return AuthenticationResponse.builder()
                .status(200)
                .token(jwtService.generateToken(user))
                .isMfaEnabled(true)
                .build();
    }

    public Object disableMfa(User user, String code) {
        if (!attemptLimiter.tryAcquire("mfa-disable:" + user.getEmail(), 10, WINDOW)) {
            throw new ApiRequestException(TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS);
        }
        if (user.getSecret() == null || tfaService.isOtpNotValid(user.getSecret(), code)) {
            return AuthenticationResponse.builder()
                    .status(401)
                    .message("invalid code")
                    .build();
        }
        attemptLimiter.reset("mfa-disable:" + user.getEmail());
        user.setMfaEnabled(false);
        repository.save(user);
        return AuthenticationResponse.builder()
                .status(200)
                .message("mfa disabled")
                .build();
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
