package io.github.acwilan.laravel4j.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.acwilan.laravel4j.database.queue.QueueBackend;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/** Enqueues notifications for delivery by a {@link QueueWorker}. */
public final class QueuedNotifications {
    /** The queue job type used for notification delivery. */
    public static final String JOB_TYPE = "notification.send";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final QueueBackend queue;

    /** Creates a notification dispatcher using the supplied queue. */
    public QueuedNotifications(QueueBackend queue) {
        this.queue = Objects.requireNonNull(queue);
    }

    /** Enqueues a notification with the given retry settings. */
    public UUID dispatch(Notification notification, int maxAttempts, Duration backoff) {
        String payload;
        try {
            payload = JSON.writeValueAsString(Objects.requireNonNull(notification));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Could not encode notification", exception);
        }
        return queue.dispatch(JOB_TYPE, payload, maxAttempts, backoff);
    }

    /** Creates the handler that delivers queued notifications. */
    public static QueueWorker.Handler handler(NotificationSender sender) {
        Objects.requireNonNull(sender);
        return job -> sender.send(JSON.readValue(job.payload(), Notification.class));
    }
}
