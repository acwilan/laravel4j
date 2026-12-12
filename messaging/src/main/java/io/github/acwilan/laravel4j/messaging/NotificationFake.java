package io.github.acwilan.laravel4j.messaging;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Captures notification deliveries in memory for inspection. */
public final class NotificationFake implements NotificationSender {
    private final ConcurrentLinkedQueue<Notification> deliveries = new ConcurrentLinkedQueue<>();

    /** {@inheritDoc} */
    @Override
    public void send(Notification notification) {
        deliveries.add(notification);
    }

    /** Returns a snapshot of captured notifications. */
    public List<Notification> deliveries() {
        return List.copyOf(deliveries);
    }
}
