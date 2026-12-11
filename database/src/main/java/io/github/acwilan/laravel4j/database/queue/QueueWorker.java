package io.github.acwilan.laravel4j.database.queue;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/** Runs registered handlers for jobs leased from a queue. */
public final class QueueWorker {
    private final QueueBackend queue;
    private final Object idle = new Object();
    private volatile boolean stopping;
    private final Map<String, Handler> handlers;
    private final long leaseMillis;

    /** Creates a worker for a PostgreSQL queue. */
    public QueueWorker(PostgresQueue queue, Map<String, Handler> handlers, Duration lease) {
        this((QueueBackend) queue, handlers, lease);
    }

    /** Creates a worker for any supported queue backend. */
    public QueueWorker(QueueBackend queue, Map<String, Handler> handlers, Duration lease) {
        this.queue = Objects.requireNonNull(queue);
        this.handlers = Map.copyOf(handlers);
        leaseMillis = lease.toMillis();
        if (leaseMillis < 1) {
            throw new IllegalArgumentException("Lease must be at least one millisecond.");
        }
    }

    /** Processes a job or its reservation. */
    @FunctionalInterface
    public interface Handler {
        /** Processes a job payload. */
        void handle(PostgresQueue.Job job) throws Exception;

        /** Processes the job associated with a reservation. */
        default void handleReservation(QueueBackend.Reservation reservation) throws Exception {
            handle(reservation.job());
        }
    }

    /** Processes one available job or archives an expired final attempt. */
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

    /** Polls and processes jobs until interrupted. */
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

    /** Wakes an idle worker and lets any in-progress poll and handler finish. */
    public void stop() {
        synchronized (idle) {
            stopping = true;
            idle.notifyAll();
        }
    }
}
