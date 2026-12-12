package io.github.acwilan.laravel4j.messaging;

import jakarta.mail.MessagingException;

/** Delivers email through a configured transport. */
@FunctionalInterface
public interface MailTransport {
    /**
     * Sends the supplied mail message synchronously.
     *
     * @param message email to send
     * @throws MessagingException if the transport rejects the message or delivery fails
     */
    void send(MailMessage message) throws MessagingException;
}
