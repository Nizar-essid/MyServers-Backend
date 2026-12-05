package com.myservers.backend.security.sessions;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.config.JwtService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Sign-ins of the v2 app: a refresh token in an HttpOnly cookie, exchanged for short access tokens.
 *
 * <ul>
 *   <li>Each refresh replaces the refresh token. The replaced one still works for {@link #ROTATION_GRACE}
 *       (two tabs refreshing at once), without being replaced again; presented later, it means it was
 *       copied, and the whole sign-in is revoked.</li>
 *   <li>A sign-in ends after its idle time without activity, and in any case after its maximum lifetime.
 *       "Stay signed in" lengthens both.</li>
 *   <li>Access tokens carry the sign-in id: once it is revoked, its access tokens are refused at once
 *       ({@link #isLive}).</li>
 * </ul>
 */
@Slf4j
@Service
public class SignInSessionService {

    static final Duration ROTATION_GRACE = Duration.ofSeconds(30);
    private static final int TOKEN_BYTES = 32;
    private static final int MAX_USER_AGENT = 200;

    public static final String REASON_SIGN_OUT = "SIGN_OUT";
    public static final String REASON_REUSED = "TOKEN_REUSED";
    public static final String REASON_PASSWORD = "PASSWORD_CHANGED";
    public static final String REASON_ACCOUNT = "ACCOUNT_CHANGED";
    public static final String REASON_REMOTE = "SIGNED_OUT_REMOTELY";

    private final SignInSessionRepository sessions;
    private final JwtService jwt;
    private final Duration accessTokenTtl;
    private final Duration idleTtl;
    private final Duration rememberIdleTtl;
    private final Duration maxLifetime;
    private final Duration rememberMaxLifetime;
    private final SecureRandom random = new SecureRandom();

    public SignInSessionService(SignInSessionRepository sessions, JwtService jwt,
                                @Value("${security.session.access-token-ttl:PT15M}") Duration accessTokenTtl,
                                @Value("${security.session.idle-ttl:PT12H}") Duration idleTtl,
                                @Value("${security.session.remember-idle-ttl:P30D}") Duration rememberIdleTtl,
                                @Value("${security.session.max-lifetime:P1D}") Duration maxLifetime,
                                @Value("${security.session.remember-max-lifetime:P90D}") Duration rememberMaxLifetime) {
        this.sessions = sessions;
        this.jwt = jwt;
        this.accessTokenTtl = accessTokenTtl;
        this.idleTtl = idleTtl;
        this.rememberIdleTtl = rememberIdleTtl;
        this.maxLifetime = maxLifetime;
        this.rememberMaxLifetime = rememberMaxLifetime;
    }

    /**
     * @param refreshToken the new cookie value; null when the cookie stays as it is
     */
    public record Issued(SignInSession session, String refreshToken, String accessToken, Date accessExpiresAt) {
    }

    @Transactional
    public Issued start(User user, SessionAudience audience, boolean rememberMe, String userAgent) {
        LocalDateTime now = LocalDateTime.now();
        String token = newToken();
        SignInSession session = new SignInSession();
        session.setUser(user);
        session.setAudience(audience);
        session.setRememberMe(rememberMe);
        session.setCreatedAt(now);
        session.setExpiresAt(now.plus(rememberMe ? rememberMaxLifetime : maxLifetime));
        session.setLastUsedAt(now);
        session.setUserAgent(truncate(userAgent));
        session.setTokenHash(hash(token));
        session.setTokenExpiresAt(tokenExpiry(session, now));
        sessions.save(session);
        log.info("Sign-in {} started for account {} ({})", session.getId(), user.getId(), audience);
        return issue(session, token);
    }

    /** Exchanges the refresh token of the cookie for an access token (and a new refresh token). */
    @Transactional(noRollbackFor = ApiErrorException.class)
    public Issued refresh(SessionAudience audience, String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw noSession();
        }
        String hash = hash(refreshToken);
        LocalDateTime now = LocalDateTime.now();

        Optional<SignInSession> current = sessions.findByTokenHash(hash);
        if (current.isPresent()) {
            SignInSession session = usable(current.get(), audience, now);
            if (!session.getTokenExpiresAt().isAfter(now)) {
                throw noSession();
            }
            String token = newToken();
            session.setPreviousTokenHash(session.getTokenHash());
            session.setTokenHash(hash(token));
            session.setRotatedAt(now);
            session.setLastUsedAt(now);
            session.setTokenExpiresAt(tokenExpiry(session, now));
            return issue(session, token);
        }

        Optional<SignInSession> replaced = sessions.findByPreviousTokenHash(hash);
        if (replaced.isPresent()) {
            SignInSession session = replaced.get();
            boolean withinGrace = session.getRotatedAt() != null && session.getRotatedAt().plus(ROTATION_GRACE).isAfter(now);
            if (withinGrace && session.isLive(now)) {
                usable(session, audience, now);
                session.setLastUsedAt(now);
                return issue(session, null);
            }
            if (session.getRevokedAt() == null) {
                revoke(session, REASON_REUSED, now);
                log.warn("A replaced refresh token was presented again: sign-in {} of account {} revoked",
                        session.getId(), session.getUser().getId());
            }
        }
        throw noSession();
    }

    /** Sign-out: revokes the sign-in of this cookie (the token may be the current or the replaced one). */
    @Transactional
    public void end(SessionAudience audience, String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        String hash = hash(refreshToken);
        sessions.findByTokenHash(hash).or(() -> sessions.findByPreviousTokenHash(hash))
                .filter(s -> s.getAudience() == audience && s.getRevokedAt() == null)
                .ifPresent(s -> revoke(s, REASON_SIGN_OUT, LocalDateTime.now()));
    }

    /** Ends every sign-in of the account, except {@code keep} when given. */
    @Transactional
    public int revokeAll(Integer userId, Long keep, String reason) {
        int revoked = sessions.revokeAll(userId, keep, LocalDateTime.now(), reason);
        if (revoked > 0) {
            log.info("{} sign-in(s) of account {} revoked: {}", revoked, userId, reason);
        }
        return revoked;
    }

    /** Ends the administration sign-ins of an account that is no longer an administrator. */
    @Transactional
    public int revokeAudience(Integer userId, SessionAudience audience, String reason) {
        return sessions.revokeAudience(userId, audience, LocalDateTime.now(), reason);
    }

    /** Checked on every request made with a session access token. */
    @Transactional(readOnly = true)
    public boolean isLive(long sessionId) {
        return sessions.findById(sessionId).map(s -> s.isLive(LocalDateTime.now())).orElse(false);
    }

    @Transactional(readOnly = true)
    public List<SignInSession> live(Integer userId) {
        return sessions.findLive(userId, LocalDateTime.now());
    }

    /** Signs out one of the account's own sign-ins (from the list of devices). */
    @Transactional
    public void revokeOwn(Integer userId, Long sessionId) {
        SignInSession session = sessions.findById(sessionId)
                .filter(s -> Objects.equals(s.getUser().getId(), userId) && s.isLive(LocalDateTime.now()))
                .orElseThrow(() -> ApiErrorException.notFound("SESSION_NOT_FOUND", "Sign-in not found"));
        revoke(session, REASON_REMOTE, LocalDateTime.now());
    }

    /** Rows of sign-ins that ended more than 30 days ago are of no use. */
    @Scheduled(cron = "${security.session.purge-cron:0 17 3 * * *}")
    @Transactional
    public void purge() {
        int deleted = sessions.deleteEndedBefore(LocalDateTime.now().minusDays(30));
        if (deleted > 0) {
            log.info("{} ended sign-in(s) deleted", deleted);
        }
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private SignInSession usable(SignInSession session, SessionAudience audience, LocalDateTime now) {
        if (session.getAudience() != audience || !session.isLive(now)) {
            throw noSession();
        }
        User user = session.getUser();
        if (!mayUse(user, audience)) {
            revoke(session, REASON_ACCOUNT, now);
            throw noSession();
        }
        return session;
    }

    /** Deleted and disabled accounts cannot sign in; the administration needs an administrator. */
    public static boolean mayUse(User user, SessionAudience audience) {
        if (user == null || user.getDeletedAt() != null) {
            return false;
        }
        if (audience == SessionAudience.ADMIN) {
            return user.getRole() == Role.ADMIN;
        }
        return user.getRole() != Role.USER || user.isState();
    }

    private Issued issue(SignInSession session, String refreshToken) {
        LocalDateTime accessEnd = min(LocalDateTime.now().plus(accessTokenTtl), session.getExpiresAt());
        Date expiresAt = Date.from(accessEnd.atZone(ZoneId.systemDefault()).toInstant());
        return new Issued(session, refreshToken, jwt.generateSessionToken(session.getUser(), session.getId(), expiresAt), expiresAt);
    }

    private LocalDateTime tokenExpiry(SignInSession session, LocalDateTime now) {
        return min(now.plus(session.isRememberMe() ? rememberIdleTtl : idleTtl), session.getExpiresAt());
    }

    /** How long the browser should keep the cookie: until the end of the sign-in, or the browser session. */
    public Optional<Duration> cookieLifetime(SignInSession session) {
        return session.isRememberMe()
                ? Optional.of(Duration.between(LocalDateTime.now(), session.getTokenExpiresAt()))
                : Optional.empty();
    }

    private static void revoke(SignInSession session, String reason, LocalDateTime now) {
        session.setRevokedAt(now);
        session.setRevokedReason(reason);
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        return userAgent.length() <= MAX_USER_AGENT ? userAgent : userAgent.substring(0, MAX_USER_AGENT);
    }

    private static LocalDateTime min(LocalDateTime a, LocalDateTime b) {
        return a.isBefore(b) ? a : b;
    }

    private static ApiErrorException noSession() {
        return new ApiErrorException(HttpStatus.UNAUTHORIZED, "NO_SESSION", "Sign in again");
    }
}
