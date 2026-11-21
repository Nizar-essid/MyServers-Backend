package com.myservers.backend.security.auth.services;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Server-side verification of reCAPTCHA v3 tokens.
 *
 * <p>The frontend has always sent a {@code Google_token}, but nothing checked it. Verification is
 * enforced once {@code recaptcha.secret} is configured; until then it logs a warning and allows
 * the request, so deploying this change cannot lock users out.</p>
 */
@Slf4j
@Component
public class RecaptchaVerifier {

    private static final String VERIFY_URL = "https://www.google.com/recaptcha/api/siteverify";

    private final String secret;
    private final double minimumScore;
    private final RestClient restClient = RestClient.create();
    private boolean warned;

    public RecaptchaVerifier(@Value("${recaptcha.secret:}") String secret,
                             @Value("${recaptcha.minimum-score:0.5}") double minimumScore) {
        this.secret = secret;
        this.minimumScore = minimumScore;
    }

    public boolean isHuman(String token) {
        if (secret == null || secret.isBlank()) {
            if (!warned) {
                log.warn("recaptcha.secret is not configured: reCAPTCHA tokens are not verified");
                warned = true;
            }
            return true;
        }
        if (token == null || token.isBlank()) {
            return false;
        }
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("secret", secret);
            form.add("response", token);
            Map<?, ?> body = restClient.post()
                    .uri(VERIFY_URL)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
            if (body == null || !Boolean.TRUE.equals(body.get("success"))) {
                return false;
            }
            Object score = body.get("score");
            return !(score instanceof Number number) || number.doubleValue() >= minimumScore;
        } catch (Exception e) {
            log.warn("reCAPTCHA verification failed: {}", e.getMessage());
            return false;
        }
    }
}
