package com.myservers.backend.security.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Fails fast at startup when required secrets are missing or malformed, instead of failing in
 * the middle of a purchase. The JWT key is validated by {@link JwtService}.
 */
@Component
public class SecretsValidator {

    private static final Set<Integer> AES_KEY_LENGTHS = Set.of(16, 24, 32);

    public SecretsValidator(@Value("${security.AESKEY}") String aesKey) {
        if (aesKey == null || !AES_KEY_LENGTHS.contains(aesKey.getBytes(StandardCharsets.UTF_8).length)) {
            throw new IllegalStateException("AES_KEY must be 16, 24 or 32 bytes long");
        }
    }
}
