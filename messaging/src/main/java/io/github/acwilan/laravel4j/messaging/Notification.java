package io.github.acwilan.laravel4j.messaging;

import java.util.Objects;

/** One text delivery to a destination on a named channel. */
public record Notification(String channel, String recipient, String subject, String body) {
    /** Validates the channel and message fields of a notification. */
    public Notification {
        if (channel.isBlank() || recipient.isBlank()) {
            throw new IllegalArgumentException("Notification requires a channel and recipient");
        }
        Objects.requireNonNull(subject);
        Objects.requireNonNull(body);
    }
}
