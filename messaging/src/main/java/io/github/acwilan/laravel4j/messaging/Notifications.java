package io.github.acwilan.laravel4j.messaging;

import java.util.Map;
import java.util.Objects;

/**
 * Routes each notification synchronously to the sender registered for its
 * exact channel name. Use {@link #mail(MailTransport)} to register a channel
 * that delivers through a configured mail transport.
 */
public final class Notifications implements NotificationSender {
    private final Map<String, NotificationSender> channels;

    /**
     * Copies the channel registry for use by this router.
     *
     * @param channels senders keyed by channel name
     * @throws NullPointerException if the map, any name, or any sender is null
     */
    public Notifications(Map<String, NotificationSender> channels) {
        this.channels = Map.copyOf(channels);
    }

    /**
     * Adapts a mail transport by forwarding the recipient, subject, and body as
     * a {@link MailMessage}. Transport failures propagate to the caller.
     *
     * @param transport transport used for delivery
     * @return sender suitable for registration under a mail channel name
     * @throws NullPointerException if the transport is null
     */
    public static NotificationSender mail(MailTransport transport) {
        Objects.requireNonNull(transport);
        return notification -> transport.send(new MailMessage(
                notification.recipient(), notification.subject(), notification.body()));
    }

    /**
     * Dispatches the notification to its configured channel.
     *
     * @param notification notification to route and send
     * @throws IllegalArgumentException if the channel is unregistered
     * @throws Exception if the registered sender fails
     */
    @Override
    public void send(Notification notification) throws Exception {
        var channel = channels.get(notification.channel());
        if (channel == null) {
            throw new IllegalArgumentException("No registered notification channel");
        }
        channel.send(notification);
    }
}
