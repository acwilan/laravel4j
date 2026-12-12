package io.github.acwilan.laravel4j.database.queue;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * Runs handlers synchronously on the thread calling {@link #workOne()} or
 * {@link #run(Duration)}. Missing handlers and handler exceptions are reported
 * to the reservation for retry or archival. The worker stores an exception's
 * class name as the failure reason. Interruption can leave work leased until
 * expiry, and backend failures propagate to the caller.
 */
public final class QueueWorker {
    private final QueueBackend queue;
    private final Object idle = new Object();
    private volatile boolean stopping;
    private final Map<String, Handler> handlers;
    private final long leaseMillis;

    /**
     * Creates a worker for a PostgreSQL queue.
     *
     * @param queue caller-managed PostgreSQL queue
     * @param handlers handlers keyed by job type
     * @param lease positive duration of at least one millisecond, subject to backend limits
     * @throws IllegalArgumentException if the lease is shorter than one millisecond
     */
    public QueueWorker(PostgresQueue queue, Map<String, Handler> handlers, Duration lease) {
        this((QueueBackend) queue, handlers, lease);
    }

    /**
     * Creates a worker with a snapshot of its handler registry.
     *
     * @param queue caller-managed queue backend
     * @param handlers handlers keyed by job type
     * @param lease positive duration of at least one millisecond, subject to backend limits
     * @throws IllegalArgumentException if the lease is shorter than one millisecond
     */
    public QueueWorker(QueueBackend queue, Map<String, Handler> handlers, Duration lease) {
        this.queue = Objects.requireNonNull(queue);
        this.handlers = Map.copyOf(handlers);
        leaseMillis = lease.toMillis();
        if (leaseMillis < 1) {
            throw new IllegalArgumentException("Lease must be at least one millisecond.");
        }
    }

    /**
     * Processes a delivered job. Implementations should tolerate redelivery.
     */
    @FunctionalInterface
    public interface Handler {
        /**
         * Processes a job payload.
         *
         * @param job delivered job
         * @throws Exception if processing fails or is interrupted
         */
        void handle(PostgresQueue.Job job) throws Exception;

        /**
         * Processes a reservation through {@link #handle(PostgresQueue.Job)} by default.
         *
         * @param reservation the active delivery
         * @throws Exception if processing fails or is interrupted
         */
        default void handleReservation(QueueBackend.Reservation reservation) throws Exception {
            handle(reservation.job());
        }
    }

    /**
     * Polls once and processes any reservation. A normal handler return is
     * followed by acknowledgement unless the worker thread is interrupted.
     *
     * @return whether a job was handled, reported failed, or archived during polling,
     * or false if stopped or idle
     * @throws InterruptedException if the thread or handler is interrupted
     */
    public boolean workOne() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (stopping) {
            return false;
        }
        var poll = queue.poll(leaseMillis);
        if (poll.reservation().isEmpty()) {
            return poll.archived();
        }
        var reservation = poll.reservation().orElseThrow();
        var job = reservation.job();
        var handler = handlers.get(job.type());
        if (handler == null) {
            reservation.fail("No registered handler");
            return true;
        }
        try {
            handler.handleReservation(reservation);
        } catch (InterruptedException exception) {
            throw exception;
        } catch (Exception exception) {
            reservation.fail(exception.getClass().getName());
            return true;
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        reservation.complete();
        return true;
    }

    /**
     * Polls and processes jobs until stopped or interrupted. Waits only when a
     * poll reports no work.
     *
     * @param idlePoll positive interval between idle polls
     * @throws IllegalArgumentException if the interval is zero or negative
     * @throws InterruptedException if interrupted while working or waiting
     */
    public void run(Duration idlePoll) throws InterruptedException {
        if (idlePoll.isNegative() || idlePoll.isZero()) {
            throw new IllegalArgumentException("Idle poll interval must be positive.");
        }
        while (!stopping) {
            if (!workOne()) {
                synchronized (idle) {
                    if (!stopping) {
                        idle.wait(idlePoll.toMillis(), idlePoll.toNanosPart() % 1_000_000);
                    }
                }
            }
        }
    }

    /**
     * Requests a permanent stop, wakes an idle loop, and lets any operation
     * already in progress finish. Returns without waiting for that work.
     */
    public void stop() {
        synchronized (idle) {
            stopping = true;
            idle.notifyAll();
        }
    }
}
