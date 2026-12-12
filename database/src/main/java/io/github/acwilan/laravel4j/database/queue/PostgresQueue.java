package io.github.acwilan.laravel4j.database.queue;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.exception.DataAccessException;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A durable queue backed by the application-managed PostgreSQL tables
 * {@code laravel4j_jobs} and {@code laravel4j_failed_jobs}. Create both tables
 * before starting workers. Polling claims
 * available rows using row locks with {@code SKIP LOCKED}. Lease tokens
 * fence stale acknowledgements. Failed jobs are released after backoff
 * or moved to the failure table when their attempt budget is exhausted.
 */
public final class PostgresQueue implements QueueBackend {
    private final DSLContext sql;

    /**
     * Creates a queue backed by a caller-managed PostgreSQL context. To enqueue
     * alongside application changes, dispatch through a queue constructed with
     * the transaction's context.
     *
     * @param sql PostgreSQL context with access to the queue tables
     */
    public PostgresQueue(DSLContext sql) {
        this.sql = Objects.requireNonNull(sql);
    }

    /**
     * A leased job and its current delivery attempt, including for SQS deliveries.
     *
     * @param id stable job identifier
     * @param type handler name
     * @param payload job data
     * @param attempt one-based delivery attempt
     */
    public record Job(UUID id, String type, String payload, int attempt) {}

    /** Handles a job within a PostgreSQL transaction. */
    @FunctionalInterface
    public interface TransactionalHandler {
        /**
         * Processes a job using the transaction that will consume it.
         *
         * @param job leased job
         * @param transaction context borrowed for the duration of the handler
         * @throws Exception if processing fails or is interrupted and must roll back
         */
        void handle(Job job, DSLContext transaction) throws Exception;
    }

    /** {@inheritDoc} */
    @Override
    public UUID dispatch(String type, String payload, int maxAttempts, Duration backoff) {
        long backoffMillis = QueueBackend.validateDispatch(type, payload, maxAttempts, backoff);
        UUID id = UUID.randomUUID();
        sql.execute("""
                INSERT INTO laravel4j_jobs (id, job_type, payload, max_attempts, backoff_ms)
                VALUES (?, ?, ?, ?, ?)
                """, id, type, payload, maxAttempts, backoffMillis);
        return id;
    }

    /** {@inheritDoc} */
    @Override
    public QueueStatus status() {
        return sql.fetchSingle("""
                SELECT count(*) FILTER (WHERE available_at <= statement_timestamp()) AS ready,
                       count(*) FILTER (WHERE available_at > statement_timestamp() AND lease_token IS NOT NULL) AS in_flight,
                       count(*) FILTER (WHERE available_at > statement_timestamp() AND lease_token IS NULL) AS delayed,
                       (SELECT count(*) FROM laravel4j_failed_jobs) AS failed
                FROM laravel4j_jobs
                """).map(row -> new QueueStatus(row.get("ready", Long.class), row.get("in_flight", Long.class),
                row.get("delayed", Long.class), row.get("failed", Long.class), false));
    }

    /** {@inheritDoc} */
    @Override
    public List<FailedJob> failedJobs(int limit) {
        return sql.fetch("""
                SELECT * FROM laravel4j_failed_jobs ORDER BY failed_at DESC, id LIMIT ?
                """, QueueBackend.validateLimit(limit)).map(PostgresQueue::failedJob);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<FailedJob> failedJob(UUID id) {
        return sql.fetchOptional("SELECT * FROM laravel4j_failed_jobs WHERE id = ?", id).map(PostgresQueue::failedJob);
    }

    /** {@inheritDoc} */
    @Override
    public boolean retry(UUID id) {
        return sql.execute("""
                WITH failed AS (
                    DELETE FROM laravel4j_failed_jobs WHERE id = ? RETURNING *
                )
                INSERT INTO laravel4j_jobs (id, job_type, payload, max_attempts, backoff_ms)
                SELECT id, job_type, payload, max_attempts, backoff_ms FROM failed
                """, id) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public Poll poll(long leaseMillis) {
        if (leaseMillis < 1) {
            throw new IllegalArgumentException("Lease must be at least one millisecond.");
        }
        boolean archived = archiveExpired();
        UUID token = UUID.randomUUID();
        var claimed = sql.fetchOptional("""
                WITH candidate AS (
                    SELECT id FROM laravel4j_jobs
                    WHERE available_at <= statement_timestamp() AND attempts < max_attempts
                    ORDER BY available_at, id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE laravel4j_jobs AS job
                SET attempts = attempts + 1, lease_token = ?,
                    available_at = clock_timestamp() + (? * INTERVAL '1 millisecond')
                FROM candidate
                WHERE job.id = candidate.id
                RETURNING job.id, job.job_type, job.payload, job.attempts
                """, token, leaseMillis).<Reservation>map(row -> new PostgresReservation(
                new Job(row.get("id", UUID.class), row.get("job_type", String.class),
                        row.get("payload", String.class), row.get("attempts", Integer.class)), token));
        return new Poll(claimed, archived);
    }

    /**
     * Runs a handler after locking and verifying the current PostgreSQL reservation.
     * The handler's SQL changes and job removal commit together. A thrown exception
     * or interruption before removal rolls back the transaction. External side
     * effects need their own idempotency mechanism.
     *
     * @param handler callback that uses the supplied transaction context
     * @return a worker handler that requires a PostgreSQL queue reservation
     */
    public QueueWorker.Handler transactional(TransactionalHandler handler) {
        Objects.requireNonNull(handler);
        return new QueueWorker.Handler() {
            @Override
            public void handle(Job job) {
                throw new IllegalStateException("A PostgreSQL queue reservation is required.");
            }

            @Override
            public void handleReservation(Reservation reservation) throws Exception {
                if (!(reservation instanceof PostgresReservation postgres)) {
                    throw new IllegalStateException("A PostgreSQL queue reservation is required.");
                }
                runTransaction(postgres, handler);
            }
        };
    }

    private void runTransaction(PostgresReservation reservation, TransactionalHandler handler) throws Exception {
        var job = reservation.job();
        try {
            sql.transaction(configuration -> {
                var transaction = configuration.dsl();
                var active = transaction.fetchOptional("""
                        SELECT id FROM laravel4j_jobs
                        WHERE id = ? AND lease_token = ? AND available_at > clock_timestamp()
                        FOR UPDATE
                        """, job.id(), reservation.token);
                if (active.isEmpty()) {
                    return;
                }
                handler.handle(job, transaction);
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                transaction.execute("DELETE FROM laravel4j_jobs WHERE id = ?", job.id());
            });
        } catch (DataAccessException exception) {
            if (exception.getCause() instanceof Exception cause && !(cause instanceof RuntimeException)) {
                throw cause;
            }
            throw exception;
        }
    }

    private static FailedJob failedJob(Record row) {
        return new FailedJob(row.get("id", UUID.class), row.get("job_type", String.class),
                row.get("payload", String.class), row.get("attempts", Integer.class),
                row.get("error", String.class), row.get("failed_at", OffsetDateTime.class).toInstant());
    }

    private boolean archiveExpired() {
        return sql.execute("""
                WITH expired AS (
                    SELECT id FROM laravel4j_jobs
                    WHERE available_at <= statement_timestamp() AND attempts = max_attempts
                    ORDER BY available_at, id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                ), removed AS (
                    DELETE FROM laravel4j_jobs USING expired WHERE laravel4j_jobs.id = expired.id
                    RETURNING laravel4j_jobs.*
                )
                INSERT INTO laravel4j_failed_jobs (id, job_type, payload, attempts, max_attempts, backoff_ms, error)
                SELECT id, job_type, payload, attempts, max_attempts, backoff_ms, 'Final attempt lease expired' FROM removed
                """) == 1;
    }

    /** A PostgreSQL job reservation bound to its current lease. */
    private final class PostgresReservation implements Reservation {
        private final Job job;
        private final UUID token;

        private PostgresReservation(Job job, UUID token) {
            this.job = job;
            this.token = token;
        }

        @Override
        public Job job() {
            return job;
        }

        @Override
        public void complete() {
            sql.execute("""
                    DELETE FROM laravel4j_jobs
                    WHERE id = ? AND lease_token = ? AND available_at > clock_timestamp()
                    """, job.id(), token);
        }

        @Override
        public void fail(String error) {
            sql.execute("""
                    WITH removed AS (
                        DELETE FROM laravel4j_jobs
                        WHERE id = ? AND lease_token = ? AND available_at > clock_timestamp()
                            AND attempts = max_attempts
                        RETURNING *
                    ), released AS (
                        UPDATE laravel4j_jobs
                        SET available_at = clock_timestamp() + (backoff_ms * INTERVAL '1 millisecond'),
                            lease_token = NULL
                        WHERE id = ? AND lease_token = ? AND available_at > clock_timestamp()
                            AND attempts < max_attempts
                    )
                    INSERT INTO laravel4j_failed_jobs (id, job_type, payload, attempts, max_attempts, backoff_ms, error)
                    SELECT id, job_type, payload, attempts, max_attempts, backoff_ms, ? FROM removed
                    """, job.id(), token, job.id(), token, error);
        }
    }
}
