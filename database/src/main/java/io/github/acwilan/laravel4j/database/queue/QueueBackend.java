package io.github.acwilan.laravel4j.database.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** An at-least-once queue. Handlers must tolerate re-delivery. */
public interface QueueBackend {
    /** Enqueues a job with the given retry limit and backoff. */
    UUID dispatch(String type, String payload, int maxAttempts, Duration backoff);

    /** Returns the current queue counts. */
    QueueStatus status();

    /** Lists archived failures up to the supplied limit. */
    List<FailedJob> failedJobs(int limit);

    /** Looks up an archived failure by job ID. */
    Optional<FailedJob> failedJob(UUID id);

    /** Requeues a failed job with a fresh attempt budget. */
    boolean retry(UUID id);

    /** Reserves at most one job and may archive an exhausted lease. */
    Poll poll(long leaseMillis);

    /** Counts jobs by queue state and indicates whether the counts are approximate. */
    record QueueStatus(long ready, long inFlight, long delayed, long failed, boolean approximate) {}

    /** Records a job that exhausted its configured attempts. */
    record FailedJob(UUID id, String type, String payload, int attempts, String error, Instant failedAt) {}

    /** Contains a reservation or reports an exhausted job archived during polling. */
    record Poll(Optional<Reservation> reservation, boolean archived) {}

    /** Represents a job held under a worker lease. */
    interface Reservation {
        /** Returns the job associated with this lease. */
        PostgresQueue.Job job();

        /** Acknowledges successful processing. */
        void complete();

        /** Reports a failure for retry or archival. */
        void fail(String error);
    }

    /** Validates dispatch arguments and returns the backoff in milliseconds. */
    static long validateDispatch(String type, String payload, int maxAttempts, Duration backoff) {
        Objects.requireNonNull(payload);
        if (type.isBlank() || maxAttempts < 1 || backoff.isNegative()) {
            throw new IllegalArgumentException("Dispatch requires a job type, positive attempts and nonnegative backoff.");
        }
        return backoff.toMillis();
    }

    /** Validates and returns the failed-job listing limit. */
    static int validateLimit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Failed job limit must be positive.");
        }
        return limit;
    }
}
