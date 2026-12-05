package com.myservers.backend.security.sessions;

import java.util.Locale;
import java.util.Optional;

/** The two signed-in areas of the app; each has its own cookie, so both can be open in one browser. */
public enum SessionAudience {
    CLIENT("ms_session_client"),
    ADMIN("ms_session_admin");

    private final String cookieName;

    SessionAudience(String cookieName) {
        this.cookieName = cookieName;
    }

    public String cookieName() {
        return cookieName;
    }

    public static Optional<SessionAudience> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
