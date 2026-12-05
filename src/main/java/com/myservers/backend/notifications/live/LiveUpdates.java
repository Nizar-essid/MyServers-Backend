package com.myservers.backend.notifications.live;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Server-sent events telling a signed-in app that something changed for its account, so it reloads that
 * part at once instead of waiting for its next poll.
 * <p>
 * The events carry no data: only which part changed ({@link Topic}). The app reads the change through the
 * usual authenticated endpoints, so nothing personal travels on the stream. A stream lasts at most as long
 * as an access token ({@link #STREAM_LIFETIME}); the app then reconnects with a fresh token, so an account
 * that was disabled or signed out cannot keep listening. Connections are kept in memory: with several API
 * instances, each one tells its own connections (the app also polls as a fallback).
 */
@Slf4j
@Component
public class LiveUpdates {

    /** What changed for the account. */
    public enum Topic {
        /** A notification arrived or was withdrawn: reload the bell. */
        NOTIFICATIONS("notifications"),
        /** The balance moved: reload the profile (balance in the top bar) and the wallet. */
        BALANCE("balance");

        private final String event;

        Topic(String event) {
            this.event = event;
        }

        public String event() {
            return event;
        }
    }

    static final Duration STREAM_LIFETIME = Duration.ofMinutes(15);
    /** Tabs and devices of one account listening at once; the oldest is closed beyond that. */
    static final int MAX_STREAMS_PER_ACCOUNT = 5;

    private final Map<Integer, List<SseEmitter>> streams = new ConcurrentHashMap<>();

    /** A new stream for the account, opened with a {@code ready} event. */
    public SseEmitter open(Integer userId) {
        SseEmitter emitter = new SseEmitter(STREAM_LIFETIME.toMillis());
        List<SseEmitter> own = streams.computeIfAbsent(userId, id -> new CopyOnWriteArrayList<>());
        while (own.size() >= MAX_STREAMS_PER_ACCOUNT) {
            SseEmitter oldest = own.remove(0);
            oldest.complete();
        }
        own.add(emitter);
        Runnable forget = () -> forget(userId, emitter);
        emitter.onCompletion(forget);
        emitter.onTimeout(forget);
        emitter.onError(error -> forget.run());
        send(userId, emitter, SseEmitter.event().name("ready").data("{}"));
        return emitter;
    }

    /**
     * Tells the account's open streams that {@code topic} changed, once the current transaction has
     * committed (immediately outside a transaction). Accounts with no open stream cost nothing.
     */
    public void changed(Integer userId, Topic topic) {
        if (userId == null || !listening(userId)) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(userId, topic);
                }
            });
        } else {
            publish(userId, topic);
        }
    }

    public boolean listening(Integer userId) {
        List<SseEmitter> own = streams.get(userId);
        return own != null && !own.isEmpty();
    }

    /** Open streams, all accounts together. */
    public int openStreams() {
        return streams.values().stream().mapToInt(List::size).sum();
    }

    /** A comment line now and then keeps proxies from closing a quiet stream. */
    @Scheduled(fixedRate = 25_000, initialDelay = 25_000)
    void keepAlive() {
        streams.forEach((userId, own) -> own.forEach(emitter -> send(userId, emitter, SseEmitter.event().comment("keep-alive"))));
    }

    private void publish(Integer userId, Topic topic) {
        List<SseEmitter> own = streams.get(userId);
        if (own != null) {
            own.forEach(emitter -> send(userId, emitter, SseEmitter.event().name(topic.event()).data("{}")));
        }
    }

    private void send(Integer userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            // The app went away (tab closed, network lost): drop the stream.
            forget(userId, emitter);
            try {
                emitter.complete();
            } catch (IllegalStateException ignored) {
                // Already completed.
            }
        }
    }

    private void forget(Integer userId, SseEmitter emitter) {
        streams.computeIfPresent(userId, (id, own) -> {
            own.remove(emitter);
            return own.isEmpty() ? null : own;
        });
    }
}
