package com.myservers.backend.security.account;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.auth.services.AttemptLimiter;
import com.myservers.backend.security.auth.tfa.TwoFactorAuthenticationService;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.sessions.SignInSessionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Date;

/**
 * Password and two-factor settings of the signed-in account (API v2). Replaces
 * users/basic/changeUserPassword, auth/get_2fa_qr_code, auth/isMfaEnabled, auth/register_mfa and
 * auth/disable_mfa: real HTTP statuses, a limit on wrong current passwords and codes, the password
 * policy of the rest of the app, and no legacy bearer token handed out when 2FA is turned on.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class AccountSecurityController {

    private static final int MIN_PASSWORD = 8;
    private static final int MAX_PASSWORD = 128;
    private static final int MAX_ATTEMPTS = 5;
    private static final Duration WINDOW = Duration.ofMinutes(15);

    public record PasswordChange(String currentPassword, String newPassword) {
    }

    public record CodeRequest(String code) {
    }

    public record TwoFactorState(boolean enabled) {
    }

    public record TwoFactorSetup(String qrCodeDataUri) {
    }

    private final JwtService jwtService;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TwoFactorAuthenticationService tfa;
    private final AttemptLimiter limiter;
    private final SignInSessionService sessions;

    /** Signs the other devices out; this one stays signed in. */
    @PostMapping("/account/password")
    @Transactional
    public ResponseEntity<Void> changePassword(@RequestBody(required = false) PasswordChange change, HttpServletRequest request) {
        User user = jwtService.getUser();
        String current = change == null ? null : change.currentPassword();
        String next = change == null ? null : change.newPassword();
        if (next == null || next.length() < MIN_PASSWORD) {
            throw ApiErrorException.badRequest("PASSWORD_TOO_SHORT", "The password needs at least 8 characters");
        }
        if (next.length() > MAX_PASSWORD) {
            throw ApiErrorException.badRequest("PASSWORD_TOO_LONG", "The password is too long");
        }
        String key = "password-change:" + user.getId();
        if (!limiter.tryAcquire(key, MAX_ATTEMPTS, WINDOW)) {
            throw tooManyAttempts();
        }
        if (current == null || !passwordEncoder.matches(current, user.getPassword())) {
            throw ApiErrorException.badRequest("WRONG_PASSWORD", "The current password is not correct");
        }
        if (passwordEncoder.matches(next, user.getPassword())) {
            throw ApiErrorException.badRequest("SAME_PASSWORD", "Choose a password different from the current one");
        }
        limiter.reset(key);
        user.setPassword(passwordEncoder.encode(next));
        user.setDate_latest_update(new Date());
        users.save(user);
        sessions.revokeAll(user.getId(), currentSession(request), SignInSessionService.REASON_PASSWORD);
        log.info("Password of account {} changed by its owner", user.getId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/two-factor")
    public TwoFactorState twoFactor() {
        return new TwoFactorState(jwtService.getUser().isMfaEnabled());
    }

    /** A new secret to scan, while two-factor authentication is off. */
    @PostMapping("/two-factor/setup")
    @Transactional
    public TwoFactorSetup setup() {
        User user = jwtService.getUser();
        if (user.isMfaEnabled()) {
            throw ApiErrorException.conflict("ALREADY_ENABLED", "Two-factor authentication is already on");
        }
        user.setSecret(tfa.generateNewSecret());
        users.save(user);
        return new TwoFactorSetup(tfa.generateQrCodeImageUri(user.getSecret()));
    }

    @PostMapping("/two-factor/enable")
    @Transactional
    public TwoFactorState enable(@RequestBody(required = false) CodeRequest request) {
        User user = jwtService.getUser();
        if (user.isMfaEnabled()) {
            return new TwoFactorState(true);
        }
        if (user.getSecret() == null || user.getSecret().isBlank()) {
            throw ApiErrorException.conflict("SETUP_REQUIRED", "Scan a new QR code first");
        }
        checkCode(user, request, "mfa-enroll:");
        user.setMfaEnabled(true);
        users.save(user);
        log.info("Two-factor authentication turned on for account {}", user.getId());
        return new TwoFactorState(true);
    }

    @PostMapping("/two-factor/disable")
    @Transactional
    public TwoFactorState disable(@RequestBody(required = false) CodeRequest request) {
        User user = jwtService.getUser();
        if (!user.isMfaEnabled()) {
            return new TwoFactorState(false);
        }
        checkCode(user, request, "mfa-disable:");
        user.setMfaEnabled(false);
        user.setSecret(null);
        users.save(user);
        log.info("Two-factor authentication turned off by account {}", user.getId());
        return new TwoFactorState(false);
    }

    private void checkCode(User user, CodeRequest request, String prefix) {
        String code = request == null || request.code() == null ? "" : request.code().trim();
        String key = prefix + user.getId();
        if (!limiter.tryAcquire(key, MAX_ATTEMPTS * 2, WINDOW)) {
            throw tooManyAttempts();
        }
        if (code.isEmpty() || user.getSecret() == null || tfa.isOtpNotValid(user.getSecret(), code)) {
            throw ApiErrorException.badRequest("INVALID_CODE", "The code is not valid");
        }
        limiter.reset(key);
    }

    private static Long currentSession(HttpServletRequest request) {
        Object id = request.getAttribute(JwtService.SESSION_CLAIM);
        return id instanceof Number n ? n.longValue() : null;
    }

    private static ApiErrorException tooManyAttempts() {
        return new ApiErrorException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Too many attempts. Please try again in 15 minutes.");
    }
}
