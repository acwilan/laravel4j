package io.github.acwilan.laravel4j.messaging;

import java.util.Objects;

/**
 * A plain-text email addressed to one recipient. Address syntax is checked
 * by the transport that delivers the message.
 *
 * @param recipient destination email address
 * @param subject subject line
 * @param body plain-text message body
 */
public record MailMessage(String recipient, String subject, String body) {
    /**
     * Creates a mail message with non-null fields.
     *
     * @param recipient destination email address
     * @param subject subject line
     * @param body plain-text message body
     * @throws NullPointerException if any field is null
     */
    public MailMessage {
        Objects.requireNonNull(recipient);
        Objects.requireNonNull(subject);
        Objects.requireNonNull(body);
    }
}
