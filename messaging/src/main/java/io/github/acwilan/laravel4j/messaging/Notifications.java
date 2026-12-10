package io.github.acwilan.laravel4j.messaging;

import java.util.Map;
import java.util.Objects;

public final class Notifications implements NotificationSender {
    private final Map<String, NotificationSender> channels;

    public Notifications(Map<String, NotificationSender> channels) {
        this.channels = Map.copyOf(channels);
    }

    public static NotificationSender mail(MailTransport transport) {
        Objects.requireNonNull(transport);
        return notification -> transport.send(new MailMessage(
                notification.recipient(), notification.subject(), notification.body()));
    }

    @Override
    public void send(Notification notification) throws Exception {
        var channel = channels.get(notification.channel());
        if (channel == null) {
            throw new IllegalArgumentException("No registered notification channel");
        }
        channel.send(notification);
    }
}
