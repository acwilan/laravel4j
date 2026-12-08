package io.github.acwilan.laravel4j.database.queue;

import org.jooq.DSLContext;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** A durable queue backed by application-managed PostgreSQL tables. */
public final class PostgresQueue {
    private final DSLContext sql;

    public PostgresQueue(DSLContext sql) {
        this.sql = Objects.requireNonNull(sql);
    }

    public UUID dispatch(String type, String payload, int maxAttempts, Duration backoff) {
        Objects.requireNonNull(payload);
        if (type.isBlank() || maxAttempts < 1 || backoff.isNegative()) {
            throw new IllegalArgumentException("Dispatch requires a job type, positive attempts and nonnegative backoff.");
        }
        UUID id = UUID.randomUUID();
        sql.execute("""
                INSERT INTO laravel4j_jobs (id, job_type, payload, max_attempts, backoff_ms)
                VALUES (?, ?, ?, ?, ?)
                """, id, type, payload, maxAttempts, backoff.toMillis());
        return id;
    }

    public record Job(UUID id, String type, String payload, int attempt) {}

    Optional<Job> claim(long leaseMillis) {
        return sql.fetchOptional("""
                WITH candidate AS (
                    SELECT id FROM laravel4j_jobs
                    WHERE available_at <= statement_timestamp() AND attempts < max_attempts
                    ORDER BY available_at, id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE laravel4j_jobs AS job
                SET attempts = attempts + 1,
                    available_at = clock_timestamp() + (? * INTERVAL '1 millisecond')
                FROM candidate
                WHERE job.id = candidate.id
                RETURNING job.id, job.job_type, job.payload, job.attempts
                """, leaseMillis).map(row -> new Job(row.get("id", UUID.class), row.get("job_type", String.class),
                row.get("payload", String.class), row.get("attempts", Integer.class)));
    }

    boolean archiveExpired() {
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
                INSERT INTO laravel4j_failed_jobs (id, job_type, payload, attempts, error)
                SELECT id, job_type, payload, attempts, 'Final attempt lease expired' FROM removed
                """) == 1;
    }

    void complete(Job job) {
        sql.execute("""
                DELETE FROM laravel4j_jobs
                WHERE id = ? AND attempts = ? AND available_at > clock_timestamp()
                """, job.id(), job.attempt());
    }

    void fail(Job job, String error) {
        sql.execute("""
                WITH removed AS (
                    DELETE FROM laravel4j_jobs
                    WHERE id = ? AND attempts = ? AND available_at > clock_timestamp()
                        AND attempts = max_attempts
                    RETURNING *
                ), released AS (
                    UPDATE laravel4j_jobs
                    SET available_at = clock_timestamp() + (backoff_ms * INTERVAL '1 millisecond')
                    WHERE id = ? AND attempts = ? AND available_at > clock_timestamp()
                        AND attempts < max_attempts
                )
                INSERT INTO laravel4j_failed_jobs (id, job_type, payload, attempts, error)
                SELECT id, job_type, payload, attempts, ? FROM removed
                """, job.id(), job.attempt(), job.id(), job.attempt(), error);
    }
}
