package io.github.acwilan.laravel4j.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.acwilan.laravel4j.database.queue.QueueBackend;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * Enqueues notifications as JSON for delivery by a {@link QueueWorker}.
 * Register {@link #handler(NotificationSender)} under {@link #JOB_TYPE} in
 * the worker's handler map. The queue provides at-least-once delivery, so
 * a job may send twice if retried after delivery. Stored payloads, including
 * archived failures, contain the recipient and message text.
 */
public final class QueuedNotifications {
    /** The queue job type used for notification delivery. */
    public static final String JOB_TYPE = "notification.send";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final QueueBackend queue;

    /**
     * Creates a notification dispatcher using the supplied queue.
     *
     * @param queue backend used to store notification jobs
     * @throws NullPointerException if the queue is null
     */
    public QueuedNotifications(QueueBackend queue) {
        this.queue = Objects.requireNonNull(queue);
    }

    /**
     * Enqueues a notification with the given retry settings.
     *
     * @param notification notification to serialize as the job payload
     * @param maxAttempts positive maximum number of attempts, including the first
     * @param backoff nonnegative retry delay after a failed attempt with attempts remaining
     * @return the queued job ID
     * @throws NullPointerException if the notification is null
     * @throws IllegalArgumentException if encoding fails or the retry settings are invalid
     * @see QueueBackend#dispatch(String, String, int, Duration)
     */
    public UUID dispatch(Notification notification, int maxAttempts, Duration backoff) {
        String payload;
        try {
            payload = JSON.writeValueAsString(Objects.requireNonNull(notification));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Could not encode notification", exception);
        }
        return queue.dispatch(JOB_TYPE, payload, maxAttempts, backoff);
    }

    /**
     * Creates a handler that decodes the queued JSON and calls the supplied
     * sender. Decoding and delivery exceptions reach the worker for retry or
     * archival according to the job's attempt budget.
     *
     * @param sender sender that performs delivery when the worker runs the job
     * @return worker handler for {@link #JOB_TYPE}
     * @throws NullPointerException if the sender is null
     */
    public static QueueWorker.Handler handler(NotificationSender sender) {
        Objects.requireNonNull(sender);
        return job -> sender.send(JSON.readValue(job.payload(), Notification.class));
    }
}
