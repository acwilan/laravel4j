package io.github.acwilan.laravel4j.messaging;

import java.util.Objects;

/**
 * One text delivery to a destination on a named channel. The channel
 * interprets the recipient, subject, and body.
 *
 * @param channel nonblank channel name
 * @param recipient nonblank destination understood by the channel
 * @param subject notification subject
 * @param body notification text
 */
public record Notification(String channel, String recipient, String subject, String body) {
    /**
     * Creates a notification with a nonblank channel and recipient and non-null text fields.
     *
     * @param channel channel name
     * @param recipient destination understood by the channel
     * @param subject notification subject
     * @param body notification text
     * @throws IllegalArgumentException if the channel or recipient is blank
     * @throws NullPointerException if any field is null
     */
    public Notification {
        if (channel.isBlank() || recipient.isBlank()) {
            throw new IllegalArgumentException("Notification requires a channel and recipient");
        }
        Objects.requireNonNull(subject);
        Objects.requireNonNull(body);
    }
}
