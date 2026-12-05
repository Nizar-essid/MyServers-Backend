package com.myservers.backend.security.auth.services;


import com.myservers.backend.email.EmailService;
import com.myservers.backend.exceptions.ApiRequestException;
import com.myservers.backend.security.auth.dataTypes.AuthenticationRequest;
import com.myservers.backend.security.auth.dataTypes.AuthenticationResponse;
import com.myservers.backend.security.auth.dataTypes.ResetPasswordRequest;
import com.myservers.backend.security.auth.dataTypes.ResetPasswordResponse;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * Sign-in, two-factor authentication and password reset.
 *
 * <p>Security hotfix notes:</p>
 * <ul>
 *   <li>Public self-registration (which also created an ADMIN account) and the legacy sign-in
 *       endpoints that ignored 2FA were removed.</li>
 *   <li>A one-time code is only accepted after a successful password check
 *       ({@link MfaChallengeStore}), with a limited number of attempts.</li>
 *   <li>Unknown e-mails and wrong passwords get the same answer, so accounts cannot be enumerated.</li>
 *   <li>Password-reset tokens are verified (signature, expiry, owner) before use.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AuthenticationService {

    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final String INVALID_CREDENTIALS = "Invalid email or password";
    private static final String TOO_MANY_ATTEMPTS = "Too many attempts. Please try again in 15 minutes.";
    private static final String RESET_EMAIL_SENT = "veuillez consulter votre email pour le lien de réinitialisation";

    private final UserRepository repository;
    private final AdminRepository adminRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final TwoFactorAuthenticationService tfaService;
    private final EmailService emailService;
    private final AttemptLimiter attemptLimiter;
    private final MfaChallengeStore mfaChallenges;
    private final RecaptchaVerifier recaptchaVerifier;
    private final com.myservers.backend.security.sessions.SignInSessionService sessions;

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

    // ------------------------------------------------------------------------------------------
    // Password reset
    // ------------------------------------------------------------------------------------------

    public ResetPasswordResponse resetPassword(ResetPasswordRequest request) {
        String email = normalize(request.getEmail());
        if (email.isEmpty()) {
            throw new ApiRequestException("Email cannot be empty", HttpStatus.BAD_REQUEST);
        }
        if (!recaptchaVerifier.isHuman(request.getGoogleToken())) {
            throw new ApiRequestException("reCAPTCHA verification failed", HttpStatus.BAD_REQUEST);
        }
        if (!attemptLimiter.tryAcquire("reset:" + email, 5, WINDOW)) {
            throw new ApiRequestException(TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS);
        }

        Optional<User> account = repository.findByEmail(email);
        if (account.isEmpty()) {
            // Same answer as for a real account without 2FA: do not reveal which e-mails exist.
            return ResetPasswordResponse.builder()
                    .status(200)
                    .message(RESET_EMAIL_SENT)
                    .rightAccount(true)
                    .mfaEnabled(false)
                    .build();
        }

        User user = account.get();
        String token = jwtService.generatePasswordResetToken(user);
        user.setPasswordResetToken(token);
        repository.save(user);

        if (user.isMfaEnabled()) {
            return ResetPasswordResponse.builder()
                    .status(200)
                    .message("Password reset token generated successfully")
                    .rightAccount(true)
                    .mfaEnabled(true)
                    .build();
        }

        emailService.sendPasswordResetEmail(user.getEmail(), token, user.getFirstname());
        return ResetPasswordResponse.builder()
                .status(200)
                .message(RESET_EMAIL_SENT)
                .rightAccount(true)
                .mfaEnabled(false)
                .build();
    }

    /** 2FA accounts: exchanges a valid one-time code for the pending reset token. */
    public Object verifyMfaPasswordChange(VerificationRequest request) {
        String email = normalize(request.getEmail());
        if (!attemptLimiter.tryAcquire("reset-mfa:" + email, 5, WINDOW)) {
            throw new ApiRequestException(TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS);
        }
        User user = repository.findByEmail(email).orElse(null);
        boolean resetPending = user != null
                && user.getPasswordResetToken() != null
                && email.equalsIgnoreCase(String.valueOf(jwtService.validatePasswordResetToken(user.getPasswordResetToken())));

        if (!resetPending || user.getSecret() == null || tfaService.isOtpNotValid(user.getSecret(), request.getCode())) {
            return ResetPasswordResponse.builder()
                    .status(401)
                    .mfaEnabled(user != null && user.isMfaEnabled())
                    .message("invalid code")
                    .build();
        }
        attemptLimiter.reset("reset-mfa:" + email);
        return ResetPasswordResponse.builder()
                .status(200)
                .message("mfa verified")
                .secret(user.getPasswordResetToken())
                .rightAccount(true)
                .mfaEnabled(true)
                .build();
    }

    public ResetPasswordResponse changePassword(ResetPasswordRequest request) {
        String token = request.getSecret();
        if (token == null || token.isBlank()) {
            throw new ApiRequestException("Invalid token", HttpStatus.BAD_REQUEST);
        }
        User user = repository.findByPasswordResetToken(token)
                .orElseThrow(() -> new ApiRequestException("Invalid token", HttpStatus.BAD_REQUEST));

        String subject = jwtService.validatePasswordResetToken(token);
        if (subject == null || !subject.equalsIgnoreCase(user.getEmail())) {
            user.setPasswordResetToken(null);
            repository.save(user);
            throw new ApiRequestException("This reset link has expired. Please request a new one.", HttpStatus.BAD_REQUEST);
        }
        if (request.getPassword() == null || request.getPassword().length() < MIN_PASSWORD_LENGTH) {
            throw new ApiRequestException("Password must contain at least " + MIN_PASSWORD_LENGTH + " characters", HttpStatus.BAD_REQUEST);
        }

        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setPasswordResetToken(null);
        repository.save(user);
        // Whoever knew the old password is signed out everywhere.
        sessions.revokeAll(user.getId(), null, com.myservers.backend.security.sessions.SignInSessionService.REASON_PASSWORD);
        return ResetPasswordResponse.builder()
                .status(200)
                .message("Password changed successfully")
                .mfaEnabled(user.isMfaEnabled())
                .build();
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
