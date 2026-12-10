package io.github.acwilan.laravel4j.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.acwilan.laravel4j.database.queue.QueueBackend;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

public final class QueuedNotifications {
    public static final String JOB_TYPE = "notification.send";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final QueueBackend queue;

    public QueuedNotifications(QueueBackend queue) {
        this.queue = Objects.requireNonNull(queue);
    }

    public UUID dispatch(Notification notification, int maxAttempts, Duration backoff) {
        String payload;
        try {
            payload = JSON.writeValueAsString(Objects.requireNonNull(notification));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Could not encode notification", exception);
        }
        return queue.dispatch(JOB_TYPE, payload, maxAttempts, backoff);
    }

    public static QueueWorker.Handler handler(NotificationSender sender) {
        Objects.requireNonNull(sender);
        return job -> sender.send(JSON.readValue(job.payload(), Notification.class));
    }
}
