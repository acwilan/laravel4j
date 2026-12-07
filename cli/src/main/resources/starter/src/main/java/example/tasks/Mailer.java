package example.tasks;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

@FunctionalInterface
interface Mailer {
    void send(String recipient, String subject, String body) throws MessagingException;

    static Mailer smtp(Settings.Mail settings) {
        var properties = new Properties();
        properties.setProperty("mail.smtp.host", settings.host());
        properties.setProperty("mail.smtp.port", Integer.toString(settings.port()));
        properties.setProperty("mail.smtp.connectiontimeout", "3000");
        properties.setProperty("mail.smtp.timeout", "5000");
        properties.setProperty("mail.smtp.writetimeout", "5000");
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(settings.startTls()));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(settings.startTls()));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        var session = Session.getInstance(properties);
        return (recipient, subject, body) -> {
            var address = new InternetAddress(recipient, true);
            address.validate();
            if (address.isGroup() || !recipient.equals(address.getAddress())) {
                throw new MessagingException("Expected one recipient address");
            }
            var message = new MimeMessage(session);
            message.setFrom(new InternetAddress(settings.from(), true));
            message.setRecipient(Message.RecipientType.TO, address);
            message.setSubject(subject, StandardCharsets.UTF_8.name());
            message.setText(body, StandardCharsets.UTF_8.name());
            if (settings.username().isEmpty()) {
                Transport.send(message);
            } else {
                Transport.send(message, settings.username(), settings.password());
            }
        };
    }
}
