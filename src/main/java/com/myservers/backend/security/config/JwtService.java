package com.myservers.backend.security.config;

import com.myservers.backend.exceptions.ApiRequestException;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Issues and validates JWTs.
 *
 * <p>Every token carries a {@code typ} claim. Only {@code access} tokens authenticate API
 * requests; password-reset tokens can no longer be replayed as session tokens.</p>
 */
@Service
public class JwtService {

    public static final String TYPE_CLAIM = "typ";
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_PASSWORD_RESET = "pwd_reset";
    /** Id of the sign-in (sign_in_sessions) of a token issued by the session endpoints. */
    public static final String SESSION_CLAIM = "sid";

    private final UserRepository userRepository;
    private final SecretKey signingKey;
    private final Duration accessTokenTtl;
    private final Duration passwordResetTtl;

    public JwtService(UserRepository userRepository,
                      @Value("${security.jwt.secret}") String base64Secret,
                      @Value("${security.jwt.access-token-ttl:PT36H}") Duration accessTokenTtl,
                      @Value("${security.jwt.password-reset-ttl:PT15M}") Duration passwordResetTtl) {
        this.userRepository = userRepository;
        byte[] keyBytes = Decoders.BASE64.decode(Objects.requireNonNull(base64Secret, "security.jwt.secret is required"));
        if (keyBytes.length < 32) {
            throw new IllegalStateException("security.jwt.secret must be a base64 value of at least 256 bits");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.accessTokenTtl = accessTokenTtl;
        this.passwordResetTtl = passwordResetTtl;
    }

    public SecretKey getSigningKey() {
        return signingKey;
    }

    public String extractUserEmail(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public String generateToken(UserDetails userDetails) {
        return generateToken(new HashMap<>(), userDetails);
    }

    public String generateToken(Map<String, Object> extraClaims, UserDetails userDetails) {
        Map<String, Object> claims = new HashMap<>(extraClaims);
        claims.put(TYPE_CLAIM, TYPE_ACCESS);
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .claims(claims)
                .subject(userDetails.getUsername())
                .issuedAt(new Date(now))
                .expiration(new Date(now + accessTokenTtl.toMillis()))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    /** Short-lived access token of a sign-in of the v2 app; refused once the sign-in is revoked. */
    public String generateSessionToken(UserDetails userDetails, long sessionId, Date expiresAt) {
        return Jwts.builder()
                .claim(TYPE_CLAIM, TYPE_ACCESS)
                .claim(SESSION_CLAIM, sessionId)
                .subject(userDetails.getUsername())
                .issuedAt(new Date())
                .expiration(expiresAt)
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    public String generatePasswordResetToken(User user) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .claim(TYPE_CLAIM, TYPE_PASSWORD_RESET)
                .subject(user.getEmail())
                .issuedAt(new Date(now))
                .expiration(new Date(now + passwordResetTtl.toMillis()))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        return claimsResolver.apply(extractAllClaims(token));
    }

    /** Parses and verifies signature and expiry; throws {@link JwtException} when invalid. */
    public Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean isAccessToken(Claims claims) {
        return TYPE_ACCESS.equals(claims.get(TYPE_CLAIM, String.class));
    }

    /**
     * Returns the subject of a valid, unexpired password-reset token, or {@code null}.
     */
    public String validatePasswordResetToken(String token) {
        try {
            Claims claims = extractAllClaims(token);
            if (!TYPE_PASSWORD_RESET.equals(claims.get(TYPE_CLAIM, String.class))) {
                return null;
            }
            return claims.getSubject();
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        Claims claims = extractAllClaims(token);
        return isAccessToken(claims)
                && userDetails.getUsername().equals(claims.getSubject())
                && claims.getExpiration().after(new Date());
    }

    public boolean isTokenExpired(String token) {
        try {
            return extractAllClaims(token).getExpiration().before(new Date());
        } catch (io.jsonwebtoken.ExpiredJwtException e) {
            return true;
        }
    }

    @Transactional(readOnly = true)
    public User getUser() {
        return userRepository.findByEmail(SecurityContextHolder.getContext().getAuthentication().getName())
                .orElseThrow(() -> new ApiRequestException("user not exist", HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public Admin getAdmin() {
        return (Admin) userRepository.findByEmail(SecurityContextHolder.getContext().getAuthentication().getName())
                .orElseThrow(() -> new ApiRequestException("admin not exist", HttpStatus.NOT_FOUND));
    }
}
