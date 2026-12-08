package io.github.acwilan.laravel4j.database.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** An at-least-once queue. Handlers must tolerate re-delivery. */
public interface QueueBackend {
    UUID dispatch(String type, String payload, int maxAttempts, Duration backoff);

    QueueStatus status();

    List<FailedJob> failedJobs(int limit);

    Optional<FailedJob> failedJob(UUID id);

    /** Requeues a failed job with a fresh attempt budget. */
    boolean retry(UUID id);

    /** Reserves at most one job and may archive an exhausted lease. */
    Poll poll(long leaseMillis);

    record QueueStatus(long ready, long inFlight, long delayed, long failed, boolean approximate) {}

    record FailedJob(UUID id, String type, String payload, int attempts, String error, Instant failedAt) {}

    record Poll(Optional<Reservation> reservation, boolean archived) {}

    interface Reservation {
        PostgresQueue.Job job();

        void complete();

        void fail(String error);
    }

    static long validateDispatch(String type, String payload, int maxAttempts, Duration backoff) {
        Objects.requireNonNull(payload);
        if (type.isBlank() || maxAttempts < 1 || backoff.isNegative()) {
            throw new IllegalArgumentException("Dispatch requires a job type, positive attempts and nonnegative backoff.");
        }
        return backoff.toMillis();
    }

    static int validateLimit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Failed job limit must be positive.");
        }
        return limit;
    }
}
