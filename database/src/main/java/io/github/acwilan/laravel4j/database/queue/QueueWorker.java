package io.github.acwilan.laravel4j.database.queue;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public final class QueueWorker {
    private final PostgresQueue queue;
    private final Map<String, Handler> handlers;
    private final long leaseMillis;

    public QueueWorker(PostgresQueue queue, Map<String, Handler> handlers, Duration lease) {
        this.queue = Objects.requireNonNull(queue);
        this.handlers = Map.copyOf(handlers);
        leaseMillis = lease.toMillis();
        if (leaseMillis < 1) {
            throw new IllegalArgumentException("Lease must be at least one millisecond.");
        }
    }

    @FunctionalInterface
    public interface Handler {
        void handle(PostgresQueue.Job job) throws Exception;
    }

    /** Processes one available job or archives an expired final attempt. */
    public boolean workOne() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        boolean archived = queue.archiveExpired();
        var claimed = queue.claim(leaseMillis);
        if (claimed.isEmpty()) {
            return archived;
        }
        var job = claimed.get();
        var handler = handlers.get(job.type());
        if (handler == null) {
            queue.fail(job, "No registered handler");
            return true;
        }
        try {
            handler.handle(job);
        } catch (InterruptedException exception) {
            throw exception;
        } catch (Exception exception) {
            queue.fail(job, exception.getClass().getName());
            return true;
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        queue.complete(job);
        return true;
    }

    public void run(Duration idlePoll) throws InterruptedException {
        if (idlePoll.isNegative() || idlePoll.isZero()) {
            throw new IllegalArgumentException("Idle poll interval must be positive.");
        }
        while (true) {
            if (!workOne()) {
                Thread.sleep(idlePoll);
            }
        }
    }
}
