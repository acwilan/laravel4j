package io.github.acwilan.laravel4j.messaging;

import jakarta.mail.MessagingException;

/** Delivers email through a configured transport. */
@FunctionalInterface
public interface MailTransport {
    /** Sends the supplied mail message. */
    void send(MailMessage message) throws MessagingException;
}
