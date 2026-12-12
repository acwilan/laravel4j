package io.github.acwilan.laravel4j.messaging;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Delivers UTF-8 plain-text email to one address over SMTP. The transport
 * uses a three-second connection timeout and five-second read and write
 * timeouts. With STARTTLS enabled, the server must support the upgrade and
 * its identity is checked. Invalid addresses and SMTP failures are reported
 * as {@link MessagingException} when sending.
 */
public final class SmtpTransport implements MailTransport {
    private final Session session;
    private final String from;
    private final String username;
    private final String password;

    /**
     * Configures the connection used for subsequent deliveries.
     *
     * @param host SMTP relay hostname
     * @param port SMTP relay port
     * @param from sender email address
     * @param startTls whether to require a STARTTLS upgrade
     * @param username SMTP username, or the empty string for unauthenticated delivery
     * @param password SMTP password, unused for unauthenticated delivery
     * @throws IllegalArgumentException if authentication is configured without STARTTLS
     */
    public SmtpTransport(String host, int port, String from, boolean startTls, String username, String password) {
        if (!username.isEmpty() && !startTls) {
            throw new IllegalArgumentException("SMTP authentication requires STARTTLS");
        }
        this.from = from;
        this.username = username;
        this.password = password;
        var properties = new Properties();
        properties.setProperty("mail.smtp.host", host);
        properties.setProperty("mail.smtp.port", Integer.toString(port));
        properties.setProperty("mail.smtp.connectiontimeout", "3000");
        properties.setProperty("mail.smtp.timeout", "5000");
        properties.setProperty("mail.smtp.writetimeout", "5000");
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(startTls));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(startTls));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        session = Session.getInstance(properties);
    }

    /** {@inheritDoc} */
    @Override
    public void send(MailMessage mail) throws MessagingException {
        var address = new InternetAddress(mail.recipient(), true);
        address.validate();
        if (address.isGroup() || !mail.recipient().equals(address.getAddress())) {
            throw new MessagingException("Expected one recipient address");
        }
        var message = new MimeMessage(session);
        message.setFrom(new InternetAddress(from, true));
        message.setRecipient(Message.RecipientType.TO, address);
        message.setSubject(mail.subject(), StandardCharsets.UTF_8.name());
        message.setText(mail.body(), StandardCharsets.UTF_8.name());
        if (username.isEmpty()) {
            Transport.send(message);
        } else {
            Transport.send(message, username, password);
        }
    }
}
