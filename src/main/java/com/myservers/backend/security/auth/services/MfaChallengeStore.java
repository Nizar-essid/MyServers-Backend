package com.myservers.backend.security.auth.services;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers that an account passed the password step and may now present its one-time code.
 *
 * <p>Before this existed, {@code /auth/verify_mfa} issued a session for anyone who knew an email
 * address and a valid 6-digit code, without proof that the password had been checked. A challenge
 * is opened by a successful password check, lives for {@link #TTL}, and is destroyed after
 * {@link #MAX_FAILURES} wrong codes.</p>
 */
@Component
public class MfaChallengeStore {

    static final Duration TTL = Duration.ofMinutes(5);
    static final int MAX_FAILURES = 5;

    private record Challenge(long expiresAt, int failures) { }

    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();

    public void open(String email) {
        challenges.put(key(email), new Challenge(System.currentTimeMillis() + TTL.toMillis(), 0));
    }

    public boolean isOpen(String email) {
        Challenge challenge = challenges.get(key(email));
        return challenge != null
                && challenge.expiresAt() > System.currentTimeMillis()
                && challenge.failures() < MAX_FAILURES;
    }

    public void recordFailure(String email) {
        challenges.computeIfPresent(key(email), (k, challenge) -> challenge.failures() + 1 >= MAX_FAILURES
                ? null
                : new Challenge(challenge.expiresAt(), challenge.failures() + 1));
    }

    public void close(String email) {
        challenges.remove(key(email));
    }

    @Scheduled(fixedDelay = 5 * 60 * 1000)
    void evictExpired() {
        long now = System.currentTimeMillis();
        challenges.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
