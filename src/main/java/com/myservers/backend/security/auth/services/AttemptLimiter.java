package com.myservers.backend.security.auth.services;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window attempt counter used to slow down password guessing and one-time-code brute force.
 *
 * <p>In-memory and per instance, which is enough for the current single-instance deployment.
 * Keys are account based (not IP based) because the API sits behind a reverse proxy, where every
 * client would otherwise share the proxy's address. Replace with Bucket4j + a shared store when
 * running several instances.</p>
 */
@Component
public class AttemptLimiter {

    private static final long EVICT_AFTER_MILLIS = Duration.ofHours(2).toMillis();

    private record Window(long startedAt, int attempts) { }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    /**
     * Records one attempt for {@code key}.
     *
     * @return {@code false} when the key has exceeded {@code maxAttempts} within {@code window}
     */
    public boolean tryAcquire(String key, int maxAttempts, Duration window) {
        long now = System.currentTimeMillis();
        Window current = windows.compute(normalize(key), (k, existing) -> {
            if (existing == null || now - existing.startedAt() >= window.toMillis()) {
                return new Window(now, 1);
            }
            return new Window(existing.startedAt(), existing.attempts() + 1);
        });
        return current.attempts() <= maxAttempts;
    }

    public void reset(String key) {
        windows.remove(normalize(key));
    }

    @Scheduled(fixedDelay = 10 * 60 * 1000)
    void evictStaleWindows() {
        long cutoff = System.currentTimeMillis() - EVICT_AFTER_MILLIS;
        windows.entrySet().removeIf(entry -> entry.getValue().startedAt() < cutoff);
    }

    private static String normalize(String key) {
        return key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
    }
}
