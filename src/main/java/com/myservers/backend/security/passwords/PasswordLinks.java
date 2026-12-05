package com.myservers.backend.security.passwords;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.auth.services.AttemptLimiter;
import com.myservers.backend.security.auth.services.RecaptchaVerifier;
import com.myservers.backend.security.auth.tfa.TwoFactorAuthenticationService;
import com.myservers.backend.security.passwords.PasswordLink.Purpose;
import com.myservers.backend.security.sessions.SessionAudience;
import com.myservers.backend.security.sessions.SignInSessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Passwords are chosen through links sent by e-mail; nobody else ever sees them.
 *
 * <ul>
 *   <li>An administrator creates an account (or sends a new link): {@link Purpose#SETUP}, valid 7 days.</li>
 *   <li>"Forgot password": {@link Purpose#RESET}, valid 1 hour. The answer is the same whether the
 *       address has an account or not.</li>
 *   <li>A link works once; a newer link ends the older ones of the same account. Only the SHA-256 of
 *       the token is stored, so a copy of the database holds no usable link.</li>
 *   <li>Accounts with two-factor authentication also give a code from their app: an e-mail account
 *       alone is not enough to take them over. Five wrong codes end the link.</li>
 *   <li>Choosing the password signs the account out everywhere.</li>
 * </ul>
 *
 * <p>The e-mail is sent once the transaction has committed ({@link PasswordLinkMailer}), so no link
 * goes out for an account that was not saved, and the answer does not wait for the mail server.</p>
 */
@Slf4j
@Service
public class PasswordLinks {

    static final int MIN_PASSWORD = 8;
    static final int MAX_PASSWORD = 128;
    static final int MAX_FAILED_CODES = 5;
    private static final Duration FORGOT_WINDOW = Duration.ofMinutes(15);
    private static final int FORGOT_PER_WINDOW = 5;
    private static final Duration KEEP_ENDED = Duration.ofDays(30);

    /** What the "choose your password" page shows before the form. */
    public record LinkInfo(String purpose, String email, String firstname, boolean twoFactor, String audience,
                           LocalDateTime expiresAt) {
    }

    private final PasswordLinkRepository links;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TwoFactorAuthenticationService tfa;
    private final AttemptLimiter limiter;
    private final RecaptchaVerifier recaptcha;
    private final SignInSessionService sessions;
    private final ApplicationEventPublisher events;
    private final String linkUrl;
    private final Duration resetTtl;
    private final Duration setupTtl;
    private final SecureRandom random = new SecureRandom();

    public PasswordLinks(PasswordLinkRepository links, UserRepository users, PasswordEncoder passwordEncoder,
                         TwoFactorAuthenticationService tfa, AttemptLimiter limiter, RecaptchaVerifier recaptcha,
                         SignInSessionService sessions, ApplicationEventPublisher events,
                         @Value("${webApplication.password_link_url}") String linkUrl,
                         @Value("${security.password.reset-link-ttl:PT1H}") Duration resetTtl,
                         @Value("${security.password.setup-link-ttl:P7D}") Duration setupTtl) {
        this.links = links;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tfa = tfa;
        this.limiter = limiter;
        this.recaptcha = recaptcha;
        this.sessions = sessions;
        this.events = events;
        this.linkUrl = linkUrl;
        this.resetTtl = resetTtl;
        this.setupTtl = setupTtl;
    }

    /** Sends a new link to the account (and ends its earlier ones). */
    @Transactional
    public LocalDateTime issue(User user, Purpose purpose) {
        LocalDateTime now = LocalDateTime.now();
        links.endOpenLinks(user.getId(), now);

        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);

        PasswordLink link = new PasswordLink();
        link.setUser(user);
        link.setPurpose(purpose);
        link.setTokenHash(hash(token));
        link.setCreatedAt(now);
        link.setExpiresAt(now.plus(purpose == Purpose.SETUP ? setupTtl : resetTtl));
        links.save(link);

        events.publishEvent(new PasswordLinkIssued(user.getEmail(), user.getFirstname(), purpose, usesTwoFactor(user),
                linkUrl + token, link.getExpiresAt()));
        log.info("{} password link issued for account {}", purpose, user.getId());
        return link.getExpiresAt();
    }

    /**
     * "Forgot password". Always the same answer: whether the address has an account, is disabled or
     * unknown is never revealed (nor whether it uses two-factor authentication).
     */
    @Transactional
    public void forgot(String email, String recaptchaToken) {
        String address = normalize(email);
        if (address.isEmpty() || address.length() > 255) {
            throw ApiErrorException.badRequest("EMAIL_REQUIRED", "An e-mail address is required");
        }
        if (!recaptcha.isHuman(recaptchaToken)) {
            throw ApiErrorException.badRequest("RECAPTCHA_FAILED", "reCAPTCHA verification failed");
        }
        if (!limiter.tryAcquire("reset:" + address, FORGOT_PER_WINDOW, FORGOT_WINDOW)) {
            throw new ApiErrorException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                    "Too many attempts. Please try again in 15 minutes.");
        }
        users.findByEmail(address)
                .filter(PasswordLinks::mayChoosePassword)
                .ifPresent(user -> issue(user, Purpose.RESET));
    }

    /** The page opened from the e-mail: is the link still good, and for whom. */
    @Transactional(readOnly = true)
    public LinkInfo check(String token) {
        PasswordLink link = usable(links.findByTokenHash(hash(token)).orElse(null));
        User user = link.getUser();
        return new LinkInfo(link.getPurpose().name(), user.getEmail(), user.getFirstname(), usesTwoFactor(user),
                audience(user), link.getExpiresAt());
    }

    /**
     * Sets the password chosen through the link. Wrong codes are counted even though the request
     * fails, hence no rollback for API errors. Returns the area to sign in to ({@code client} or
     * {@code admin}).
     */
    @Transactional(noRollbackFor = ApiErrorException.class)
    public String complete(String token, String password, String code) {
        if (password == null || password.length() < MIN_PASSWORD) {
            throw ApiErrorException.badRequest("PASSWORD_TOO_SHORT", "The password needs at least 8 characters");
        }
        if (password.length() > MAX_PASSWORD) {
            throw ApiErrorException.badRequest("PASSWORD_TOO_LONG", "The password is too long");
        }
        PasswordLink link = usable(links.lockByTokenHash(hash(token)).orElse(null));
        User user = link.getUser();
        LocalDateTime now = LocalDateTime.now();

        if (usesTwoFactor(user)) {
            if (code == null || code.isBlank()) {
                throw ApiErrorException.badRequest("CODE_REQUIRED", "A code from the authenticator app is required");
            }
            if (tfa.isOtpNotValid(user.getSecret(), code.trim())) {
                link.setFailedCodes(link.getFailedCodes() + 1);
                if (link.getFailedCodes() >= MAX_FAILED_CODES) {
                    link.setUsedAt(now);
                    log.warn("Password link of account {} ended after {} wrong codes", user.getId(), MAX_FAILED_CODES);
                }
                links.save(link);
                throw ApiErrorException.badRequest("INVALID_CODE", "The code is not valid");
            }
        }

        user.setPassword(passwordEncoder.encode(password));
        user.setDate_latest_update(new Date());
        users.save(user);
        link.setUsedAt(now);
        links.saveAndFlush(link);
        links.endOpenLinks(user.getId(), now);
        // Whoever knew the previous password is signed out everywhere; a lock-out from wrong
        // passwords no longer applies.
        sessions.revokeAll(user.getId(), null, SignInSessionService.REASON_PASSWORD);
        limiter.reset("login:" + normalize(user.getEmail()));
        log.info("Password of account {} chosen through a {} link", user.getId(), link.getPurpose());
        return audience(user);
    }

    @Scheduled(cron = "0 23 3 * * *")
    @Transactional
    public void purge() {
        int removed = links.deleteEndedBefore(LocalDateTime.now().minus(KEEP_ENDED));
        if (removed > 0) {
            log.info("{} old password links removed", removed);
        }
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private static PasswordLink usable(PasswordLink link) {
        if (link == null || !link.isUsable(LocalDateTime.now()) || !mayChoosePassword(link.getUser())) {
            throw new ApiErrorException(HttpStatus.GONE, "LINK_EXPIRED", "This link has expired or was already used");
        }
        return link;
    }

    /** Deleted accounts and disabled customers cannot sign in, so they get no link. */
    static boolean mayChoosePassword(User user) {
        return SignInSessionService.mayUse(user, SessionAudience.CLIENT);
    }

    private static boolean usesTwoFactor(User user) {
        return user.isMfaEnabled() && user.getSecret() != null && !user.getSecret().isBlank();
    }

    private static String audience(User user) {
        return user.getRole() == Role.ADMIN ? "admin" : "client";
    }

    static String hash(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            // Never matches a stored hash.
            return "-";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
