package com.myservers.backend.servers.services;

import com.myservers.backend.security.config.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Date;
import java.util.function.Function;

/**
 * Signed tokens used in purchase-verification links and to wrap encrypted code values.
 *
 * <p>The signing key comes from configuration (it used to be hardcoded). Tokens carry a
 * {@code typ} claim that is never {@code access}, so they cannot authenticate API calls.</p>
 */
@Service
public class VerificationCodeService {

    private static final String TYPE_PURCHASE = "purchase";
    private static final String TYPE_CODE_VALUE = "code_value";

    private final JwtService jwtService;
    private final Duration purchaseVerificationTtl;
    private final Duration codeValueTtl;

    public VerificationCodeService(JwtService jwtService,
                                   @Value("${app.purchase.verification-ttl:PT84H}") Duration purchaseVerificationTtl,
                                   @Value("${app.purchase.code-value-ttl:PT24H}") Duration codeValueTtl) {
        this.jwtService = jwtService;
        this.purchaseVerificationTtl = purchaseVerificationTtl;
        this.codeValueTtl = codeValueTtl;
    }

    public Duration getPurchaseVerificationTtl() {
        return purchaseVerificationTtl;
    }

    public Long extractCodeID(String token) {
        return Long.valueOf(extractClaim(token, Claims::getSubject));
    }

    public String generateToken(Long idCode) {
        return sign(idCode.toString(), TYPE_PURCHASE, purchaseVerificationTtl);
    }

    public String generateTokenForCodeValue(String code) {
        return sign(code, TYPE_CODE_VALUE, codeValueTtl);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        return claimsResolver.apply(jwtService.extractAllClaims(token));
    }

    public boolean isTokenValid(String token, Long codeId) {
        Long tokenCodeId = extractCodeID(token);
        return tokenCodeId.equals(codeId) && !isTokenExpired(token);
    }

    public boolean isTokenExpired(String token) {
        try {
            return jwtService.extractAllClaims(token).getExpiration().before(new Date());
        } catch (ExpiredJwtException e) {
            return true;
        }
    }

    private String sign(String subject, String type, Duration ttl) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .claim(JwtService.TYPE_CLAIM, type)
                .subject(subject)
                .issuedAt(new Date(now))
                .expiration(new Date(now + ttl.toMillis()))
                .signWith(jwtService.getSigningKey(), Jwts.SIG.HS256)
                .compact();
    }
}
