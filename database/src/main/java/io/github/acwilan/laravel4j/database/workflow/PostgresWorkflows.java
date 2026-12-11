package io.github.acwilan.laravel4j.database.workflow;

import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueBackend;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import org.jooq.DSLContext;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Runs ordered, checkpointed workflows on a PostgreSQL queue in the same database. */
public final class PostgresWorkflows {
    public static final String JOB_TYPE = "laravel4j.workflow.step";

    private final DSLContext sql;
    private final Map<String, List<Step>> definitions;

    public PostgresWorkflows(DSLContext sql, Map<String, List<Step>> definitions) {
        this.sql = Objects.requireNonNull(sql);
        var copy = new HashMap<String, List<Step>>();
        definitions.forEach((type, steps) -> {
            if (type.isBlank() || steps.isEmpty()) {
                throw new IllegalArgumentException("A workflow requires a type and at least one step.");
            }
            copy.put(type, List.copyOf(steps));
        });
        this.definitions = Map.copyOf(copy);
    }

    @FunctionalInterface
    public interface Step {
        String run(Context context) throws Exception;
    }

    public record Context(UUID workflowId, int stepIndex, String state, DSLContext transaction) {
        public String idempotencyKey() {
            return workflowId + ":" + stepIndex;
        }
    }

    public record Progress(UUID id, String type, String state, int completedSteps, int stepCount,
                           UUID pendingJob, Optional<QueueBackend.FailedJob> failure) {
        public boolean completed() {
            return completedSteps == stepCount;
        }
    }

    /** Starts a run once per caller-supplied ID. Repeating an identical start is safe. */
    public UUID start(UUID id, String type, String input, int maxAttempts, Duration backoff) {
        Objects.requireNonNull(id);
        var steps = steps(type);
        long backoffMillis = QueueBackend.validateDispatch(type, input, maxAttempts, backoff);
        sql.transaction(configuration -> {
            var transaction = configuration.dsl();
            int inserted = transaction.execute("""
                    INSERT INTO laravel4j_workflows (id, workflow_type, input, state, step_count, max_attempts, backoff_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
                    """, id, type, input, input, steps.size(), maxAttempts, backoffMillis);
            if (inserted == 1) {
                UUID job = dispatch(transaction, id, maxAttempts, backoff);
                transaction.execute("UPDATE laravel4j_workflows SET job_id = ? WHERE id = ?", job, id);
                return;
            }
            var existing = transaction.fetchSingle("SELECT * FROM laravel4j_workflows WHERE id = ?", id);
            if (!type.equals(existing.get("workflow_type")) || !input.equals(existing.get("input"))
                    || steps.size() != existing.get("step_count", Integer.class)
                    || maxAttempts != existing.get("max_attempts", Integer.class)
                    || backoffMillis != existing.get("backoff_ms", Long.class)) {
                throw new IllegalArgumentException("The workflow ID is already bound to a different start request.");
            }
        });
        return id;
    }

    public QueueWorker.Handler handler() {
        return new PostgresQueue(sql).transactional(this::advance);
    }

    public Optional<Progress> inspect(UUID id) {
        return sql.fetchOptional("""
                SELECT w.*, f.attempts, f.error, f.failed_at
                FROM laravel4j_workflows w LEFT JOIN laravel4j_failed_jobs f ON w.job_id = f.id
                WHERE w.id = ?
                """, id).map(row -> {
                    UUID job = row.get("job_id", UUID.class);
                    var failedAt = row.get("failed_at", OffsetDateTime.class);
                    Optional<QueueBackend.FailedJob> failure = failedAt == null ? Optional.empty()
                            : Optional.of(new QueueBackend.FailedJob(job, JOB_TYPE, id.toString(),
                                    row.get("attempts", Integer.class), row.get("error", String.class),
                                    failedAt.toInstant()));
                    return new Progress(id, row.get("workflow_type", String.class), row.get("state", String.class),
                            row.get("completed_steps", Integer.class), row.get("step_count", Integer.class),
                            job, failure);
                });
    }

    private void advance(PostgresQueue.Job job, DSLContext transaction) throws Exception {
        UUID id = UUID.fromString(job.payload());
        var row = transaction.fetchSingle("SELECT * FROM laravel4j_workflows WHERE id = ? FOR UPDATE", id);
        if (!job.id().equals(row.get("job_id", UUID.class))) {
            return;
        }
        var steps = steps(row.get("workflow_type", String.class));
        if (steps.size() != row.get("step_count", Integer.class)) {
            throw new IllegalStateException("The registered workflow step count has changed.");
        }
        int index = row.get("completed_steps", Integer.class);
        String state = Objects.requireNonNull(steps.get(index).run(
                new Context(id, index, row.get("state", String.class), transaction)));
        UUID next = index + 1 == steps.size() ? null : dispatch(transaction, id,
                row.get("max_attempts", Integer.class), Duration.ofMillis(row.get("backoff_ms", Long.class)));
        transaction.execute("""
                UPDATE laravel4j_workflows SET state = ?, completed_steps = ?, job_id = ? WHERE id = ?
                """, state, index + 1, next, id);
    }

    private List<Step> steps(String type) {
        var steps = definitions.get(type);
        if (steps == null) {
            throw new IllegalArgumentException("Unknown workflow type: " + type);
        }
        return steps;
    }

    private static UUID dispatch(DSLContext transaction, UUID id, int maxAttempts, Duration backoff) {
        return new PostgresQueue(transaction).dispatch(JOB_TYPE, id.toString(), maxAttempts, backoff);
    }
}
