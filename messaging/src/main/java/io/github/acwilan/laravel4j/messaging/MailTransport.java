package io.github.acwilan.laravel4j.messaging;

import jakarta.mail.MessagingException;

@FunctionalInterface
public interface MailTransport {
    void send(MailMessage message) throws MessagingException;
}
