package io.github.acwilan.laravel4j.messaging;

import java.util.Map;
import java.util.Objects;

/** Routes notifications to a sender registered for their channel. */
public final class Notifications implements NotificationSender {
    private final Map<String, NotificationSender> channels;

    /** Configures the senders keyed by channel name. */
    public Notifications(Map<String, NotificationSender> channels) {
        this.channels = Map.copyOf(channels);
    }

    /** Adapts a mail transport to a notification sender. */
    public static NotificationSender mail(MailTransport transport) {
        Objects.requireNonNull(transport);
        return notification -> transport.send(new MailMessage(
                notification.recipient(), notification.subject(), notification.body()));
    }

    /** Dispatches the notification to its configured channel. */
    @Override
    public void send(Notification notification) throws Exception {
        var channel = channels.get(notification.channel());
        if (channel == null) {
            throw new IllegalArgumentException("No registered notification channel");
        }
        channel.send(notification);
    }
}
