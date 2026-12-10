package io.github.acwilan.laravel4j.messaging;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class NotificationFake implements NotificationSender {
    private final ConcurrentLinkedQueue<Notification> deliveries = new ConcurrentLinkedQueue<>();

    @Override
    public void send(Notification notification) {
        deliveries.add(notification);
    }

    public List<Notification> deliveries() {
        return List.copyOf(deliveries);
    }
}
