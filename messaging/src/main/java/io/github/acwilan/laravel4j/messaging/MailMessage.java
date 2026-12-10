package io.github.acwilan.laravel4j.messaging;

import java.util.Objects;

public record MailMessage(String recipient, String subject, String body) {
    public MailMessage {
        Objects.requireNonNull(recipient);
        Objects.requireNonNull(subject);
        Objects.requireNonNull(body);
    }
}
