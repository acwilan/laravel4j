package io.github.acwilan.laravel4j.messaging;

import java.util.Objects;

/** A plain-text email with a recipient, subject and body. */
public record MailMessage(String recipient, String subject, String body) {
    /** Validates the email fields. */
    public MailMessage {
        Objects.requireNonNull(recipient);
        Objects.requireNonNull(subject);
        Objects.requireNonNull(body);
    }
}
