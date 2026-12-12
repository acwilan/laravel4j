package io.github.acwilan.laravel4j.database.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * An at-least-once queue. A job can be delivered again after its lease expires,
 * including after a handler has already performed side effects. Handlers must
 * tolerate redelivery. Backend calls can propagate storage or transport failures.
 */
public interface QueueBackend {
    /**
     * Enqueues a job for delivery.
     *
     * @param type nonblank handler name
     * @param payload job data interpreted by the handler
     * @param maxAttempts maximum number of delivery attempts, including the first
     * @param backoff nonnegative delay after a failed attempt with attempts remaining
     * @return the generated job ID
     * @throws IllegalArgumentException if the type, attempt budget, or backoff is invalid
     */
    UUID dispatch(String type, String payload, int maxAttempts, Duration backoff);

    /**
     * Reads the current queue counts.
     *
     * @return counts and their approximation flag
     */
    QueueStatus status();

    /**
     * Lists current archived failures, newest first.
     *
     * @param limit positive maximum number of failures to return
     * @return matching failures
     * @throws IllegalArgumentException if the limit is less than one
     */
    List<FailedJob> failedJobs(int limit);

    /**
     * Looks up an archived failure.
     *
     * @param id job ID
     * @return the failure, or empty if it is absent
     */
    Optional<FailedJob> failedJob(UUID id);

    /**
     * Requeues a failed job with its original ID and a fresh attempt budget.
     *
     * @param id archived job ID
     * @return whether the job was requeued
     */
    boolean retry(UUID id);

    /**
     * Reserves at most one job and may archive an exhausted lease.
     *
     * @param leaseMillis positive lease duration in milliseconds, subject to backend limits
     * @return the reservation and whether an exhausted job was archived
     * @throws IllegalArgumentException if the lease duration is invalid
     */
    Poll poll(long leaseMillis);

    /**
     * Counts jobs by queue state.
     *
     * @param ready jobs available for delivery
     * @param inFlight jobs currently leased
     * @param delayed jobs waiting to become available
     * @param failed archived failures available for retry
     * @param approximate whether the backend supplies approximate counts
     */
    record QueueStatus(long ready, long inFlight, long delayed, long failed, boolean approximate) {}

    /**
     * Records a job that exhausted its attempt budget.
     *
     * @param id job ID
     * @param type handler name
     * @param payload original job data
     * @param attempts configured attempt budget exhausted by the job
     * @param error recorded failure reason
     * @param failedAt time of archival
     */
    record FailedJob(UUID id, String type, String payload, int attempts, String error, Instant failedAt) {}

    /**
     * Outcome of a single poll. A poll may both archive an exhausted job and reserve another.
     *
     * @param reservation the job claimed by this poll, if any
     * @param archived whether the poll archived an exhausted job
     */
    record Poll(Optional<Reservation> reservation, boolean archived) {}

    /**
     * Represents a job held under a worker lease. Settlement is subject to lease
     * validity. Once a lease expires, another worker may receive the job.
     */
    interface Reservation {
        /**
         * Exposes the job associated with this lease.
         *
         * @return the leased job and its delivery attempt
         */
        PostgresQueue.Job job();

        /** Acknowledges successful processing. */
        void complete();

        /**
         * Reports a failure for retry or archival according to the attempt budget.
         *
         * @param error description to store if the job is archived
         */
        void fail(String error);
    }

    /**
     * Checks common dispatch arguments before a backend writes the job.
     *
     * @param type nonblank handler name
     * @param payload non-null job data
     * @param maxAttempts positive attempt budget
     * @param backoff nonnegative retry delay
     * @return backoff in whole milliseconds
     * @throws IllegalArgumentException if the type is blank, the budget is below one,
     * or the backoff is negative
     * @throws ArithmeticException if the backoff overflows milliseconds
     */
    static long validateDispatch(String type, String payload, int maxAttempts, Duration backoff) {
        Objects.requireNonNull(payload);
        if (type.isBlank() || maxAttempts < 1 || backoff.isNegative()) {
            throw new IllegalArgumentException("Dispatch requires a job type, positive attempts and nonnegative backoff.");
        }
        return backoff.toMillis();
    }

    /**
     * Checks the failed-job listing limit.
     *
     * @param limit maximum number of rows to return
     * @return the validated limit
     * @throws IllegalArgumentException if the limit is less than one
     */
    static int validateLimit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Failed job limit must be positive.");
        }
        return limit;
    }
}
