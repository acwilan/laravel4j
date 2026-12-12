package io.github.acwilan.laravel4j.messaging;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * An in-memory {@link NotificationSender} for tests. Inject a fresh instance
 * as the sender to capture notifications before channel routing, or give it
 * to a queue worker handler to observe queued delivery. No channels or
 * external services are required. Captures are retained for the lifetime
 * of the fake.
 */
public final class NotificationFake implements NotificationSender {
    private final ConcurrentLinkedQueue<Notification> deliveries = new ConcurrentLinkedQueue<>();

    /**
     * Captures a notification in memory.
     *
     * @param notification notification to record
     * @throws NullPointerException if the notification is null
     */
    @Override
    public void send(Notification notification) {
        deliveries.add(notification);
    }

    /**
     * Returns a snapshot of captured notifications.
     *
     * @return an unmodifiable list of notifications in capture order
     */
    public List<Notification> deliveries() {
        return List.copyOf(deliveries);
    }
}
