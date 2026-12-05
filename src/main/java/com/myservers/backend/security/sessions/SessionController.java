package com.myservers.backend.security.sessions;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.api.CustomerDtos;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Sign-in of the v2 app with cookie sessions.
 *
 * <p>The refresh token travels only in an HttpOnly cookie (one per audience, SameSite, limited to the
 * session endpoints), so scripts in the page can never read it; the access token it buys lives in memory
 * for {@code security.session.access-token-ttl}. These endpoints only take JSON and refuse other sites'
 * origins, so a page of another site cannot use the cookie. The legacy bearer endpoints are unchanged.</p>
 */
@RestController
public class SessionController {

    static final String BASE = "/api/v1/auth/session";

    private final SessionSignIn signIn;
    private final SignInSessionService sessions;
    private final List<String> allowedOrigins;
    private final boolean secureCookie;
    private final String sameSite;
    private final String cookiePath;

    public SessionController(SessionSignIn signIn, SignInSessionService sessions,
                             @Value("${app.cors.allowed-origins:http://localhost:4200,https://e-satstore.com}") List<String> allowedOrigins,
                             @Value("${security.session.cookie-secure:true}") boolean secureCookie,
                             @Value("${security.session.cookie-same-site:Strict}") String sameSite,
                             @Value("${security.session.cookie-path:" + BASE + "}") String cookiePath) {
        this.signIn = signIn;
        this.sessions = sessions;
        this.allowedOrigins = allowedOrigins.stream().map(String::trim).filter(o -> !o.isEmpty()).toList();
        this.secureCookie = secureCookie;
        this.sameSite = sameSite;
        this.cookiePath = cookiePath;
    }

    public record LoginRequest(String audience, String email, String password, Boolean rememberMe) {
    }

    public record CodeRequest(String audience, String email, String code, Boolean rememberMe) {
    }

    public record AudienceRequest(String audience) {
    }

    /** Either {@code mfaRequired}, or an access token valid until {@code expiresAt} (epoch milliseconds). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SessionResponse(Boolean mfaRequired, String accessToken, Long expiresAt, String email, String audience) {
    }

    public record SignInView(Long id, String audience, LocalDateTime createdAt, LocalDateTime lastUsedAt,
                             String userAgent, boolean rememberMe, boolean current) {
    }

    // ---- Sign-in ----------------------------------------------------------------------------------

    @PostMapping(value = BASE + "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> login(@RequestBody LoginRequest body, HttpServletRequest request) {
        return answer(request, null, () -> {
            SessionAudience audience = audience(body == null ? null : body.audience());
            User user = signIn.password(audience, body.email(), body.password());
            if (user.isMfaEnabled()) {
                return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .body(new SessionResponse(true, null, null, null, null));
            }
            return started(sessions.start(user, audience, Boolean.TRUE.equals(body.rememberMe()), userAgent(request)), audience);
        });
    }

    @PostMapping(value = BASE + "/mfa", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> mfa(@RequestBody CodeRequest body, HttpServletRequest request) {
        return answer(request, null, () -> {
            SessionAudience audience = audience(body == null ? null : body.audience());
            User user = signIn.code(audience, body.email(), body.code());
            return started(sessions.start(user, audience, Boolean.TRUE.equals(body.rememberMe()), userAgent(request)), audience);
        });
    }

    /** A new access token for the cookie's sign-in. 401 NO_SESSION (and the cookie removed) when it is over. */
    @PostMapping(value = BASE + "/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> refresh(@RequestBody AudienceRequest body, HttpServletRequest request) {
        SessionAudience audience = SessionAudience.parse(body == null ? null : body.audience()).orElse(null);
        return answer(request, audience, () -> {
            SessionAudience checked = audience(body == null ? null : body.audience());
            return started(sessions.refresh(checked, cookie(request, checked)), checked);
        });
    }

    @PostMapping(value = BASE + "/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> logout(@RequestBody AudienceRequest body, HttpServletRequest request) {
        return answer(request, null, () -> {
            SessionAudience audience = audience(body == null ? null : body.audience());
            sessions.end(audience, cookie(request, audience));
            return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, clearCookie(audience).toString()).build();
        });
    }

    // ---- The account's sign-ins ("devices") ---------------------------------------------------------

    @GetMapping("/api/v1/auth/sessions")
    public List<SignInView> mine(@AuthenticationPrincipal User me, HttpServletRequest request) {
        Long current = currentSession(request);
        return sessions.live(me.getId()).stream()
                .map(s -> new SignInView(s.getId(), s.getAudience().name(), s.getCreatedAt(), s.getLastUsedAt(),
                        s.getUserAgent(), s.isRememberMe(), Objects.equals(s.getId(), current)))
                .toList();
    }

    @DeleteMapping("/api/v1/auth/sessions/{id}")
    public ResponseEntity<Void> signOut(@AuthenticationPrincipal User me, @PathVariable Long id) {
        sessions.revokeOwn(me.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /** Signs out everywhere else; the sign-in making the request stays (when it is one). */
    @PostMapping("/api/v1/auth/sessions/sign-out-others")
    public Map<String, Integer> signOutOthers(@AuthenticationPrincipal User me, HttpServletRequest request) {
        return Map.of("revoked", sessions.revokeAll(me.getId(), currentSession(request), SignInSessionService.REASON_REMOTE));
    }

    // ---- Helpers ----------------------------------------------------------------------------------

    private interface Step {
        ResponseEntity<?> run();
    }

    /** Runs a step after the origin check; an error also removes the cookie of {@code clearOnError}. */
    private ResponseEntity<?> answer(HttpServletRequest request, SessionAudience clearOnError, Step step) {
        try {
            requireAllowedOrigin(request);
            return step.run();
        } catch (ApiErrorException e) {
            ResponseEntity.BodyBuilder response = ResponseEntity.status(e.getStatus()).header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (clearOnError != null && e.getStatus() == HttpStatus.UNAUTHORIZED) {
                response.header(HttpHeaders.SET_COOKIE, clearCookie(clearOnError).toString());
            }
            return response.body(new CustomerDtos.ApiError(e.getCode(), e.getMessage()));
        }
    }

    private ResponseEntity<SessionResponse> started(SignInSessionService.Issued issued, SessionAudience audience) {
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (issued.refreshToken() != null) {
            response.header(HttpHeaders.SET_COOKIE, cookie(audience, issued.refreshToken(), sessions.cookieLifetime(issued.session())).toString());
        }
        return response.body(new SessionResponse(null, issued.accessToken(), issued.accessExpiresAt().getTime(),
                issued.session().getUser().getEmail(), audience.name()));
    }

    private ResponseCookie cookie(SessionAudience audience, String value, Optional<Duration> lifetime) {
        ResponseCookie.ResponseCookieBuilder cookie = ResponseCookie.from(audience.cookieName(), value)
                .httpOnly(true).secure(secureCookie).sameSite(sameSite).path(cookiePath);
        lifetime.ifPresent(cookie::maxAge);
        return cookie.build();
    }

    private ResponseCookie clearCookie(SessionAudience audience) {
        return cookie(audience, "", Optional.of(Duration.ZERO));
    }

    private static String cookie(HttpServletRequest request, SessionAudience audience) {
        Cookie[] cookies = request.getCookies();
        return cookies == null ? null : Arrays.stream(cookies)
                .filter(c -> audience.cookieName().equals(c.getName()))
                .map(Cookie::getValue).findFirst().orElse(null);
    }

    private static SessionAudience audience(String value) {
        return SessionAudience.parse(value)
                .orElseThrow(() -> ApiErrorException.badRequest("INVALID_AUDIENCE", "audience must be CLIENT or ADMIN"));
    }

    /** A request sent by a page of another site is refused (the cookie is SameSite as well). */
    private void requireAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || allowedOrigins.contains(origin) || origin.equals(ownOrigin(request))) {
            return;
        }
        throw new ApiErrorException(HttpStatus.FORBIDDEN, "ORIGIN_NOT_ALLOWED", "Requests from this site are refused");
    }

    private static String ownOrigin(HttpServletRequest request) {
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(request.getScheme()) && port == 80) || ("https".equals(request.getScheme()) && port == 443);
        return request.getScheme() + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }

    private static String userAgent(HttpServletRequest request) {
        return request.getHeader(HttpHeaders.USER_AGENT);
    }

    private static Long currentSession(HttpServletRequest request) {
        Object sid = request.getAttribute(JwtService.SESSION_CLAIM);
        return sid instanceof Number n ? n.longValue() : null;
    }
}
