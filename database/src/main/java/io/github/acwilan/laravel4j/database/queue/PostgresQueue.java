package io.github.acwilan.laravel4j.database.queue;

import org.jooq.DSLContext;
import org.jooq.Record;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** A durable queue backed by application-managed PostgreSQL tables. */
public final class PostgresQueue implements QueueBackend {
    private final DSLContext sql;

    public PostgresQueue(DSLContext sql) {
        this.sql = Objects.requireNonNull(sql);
    }

    public record Job(UUID id, String type, String payload, int attempt) {}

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

    @Override
    public List<FailedJob> failedJobs(int limit) {
        return sql.fetch("""
                SELECT * FROM laravel4j_failed_jobs ORDER BY failed_at DESC, id LIMIT ?
                """, QueueBackend.validateLimit(limit)).map(PostgresQueue::failedJob);
    }

    @Override
    public Optional<FailedJob> failedJob(UUID id) {
        return sql.fetchOptional("SELECT * FROM laravel4j_failed_jobs WHERE id = ?", id).map(PostgresQueue::failedJob);
    }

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
