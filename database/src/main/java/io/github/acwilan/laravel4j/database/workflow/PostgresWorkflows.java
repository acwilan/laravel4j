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

/**
 * Runs ordered, checkpointed workflows with the workflow and queue tables
 * in the same PostgreSQL database and schema. Each successful step commits its SQL
 * changes, new state, next job (if any), and acknowledgement together.
 * A failed step can be delivered again with the same state and idempotency
 * key. Keep registered definitions compatible with runs already in progress.
 * Apply the workflow schema and create the queue tables before use.
 */
public final class PostgresWorkflows {
    /** The queue job type for advancing a workflow by one step. */
    public static final String JOB_TYPE = "laravel4j.workflow.step";

    private final DSLContext sql;
    private final Map<String, List<Step>> definitions;

    /**
     * Copies workflow definitions. Each definition contains an ordered,
     * nonempty list of steps under a nonblank type.
     *
     * @param sql caller-managed PostgreSQL context for workflow and queue operations
     * @param definitions ordered step lists keyed by workflow type
     * @throws IllegalArgumentException if a type is blank or its step list is empty
     */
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

    /** A durable step in a workflow definition. */
    @FunctionalInterface
    public interface Step {
        /**
         * Processes the current state. Use the provided transaction for database
         * changes and the step idempotency key to deduplicate external effects.
         *
         * @param context the current step, its state, and its borrowed transaction
         * @return non-null state to persist for the next step or as the final result
         * @throws Exception if processing fails or is interrupted and must roll back
         */
        String run(Context context) throws Exception;
    }

    /**
     * Inputs available for the duration of a step invocation.
     *
     * @param workflowId workflow run ID
     * @param stepIndex zero-based step position
     * @param state last committed state, or the initial input for the first step
     * @param transaction active transaction borrowed for the duration of the step
     */
    public record Context(UUID workflowId, int stepIndex, String state, DSLContext transaction) {
        /**
         * Derives a key that remains the same across retries of this step.
         *
         * @return the workflow ID and zero-based step position separated by a colon
         */
        public String idempotencyKey() {
            return workflowId + ":" + stepIndex;
        }
    }

    /**
     * A snapshot of persisted workflow progress.
     *
     * @param id workflow run ID
     * @param type registered workflow type
     * @param state latest committed state
     * @param completedSteps number of committed steps
     * @param stepCount total number of steps recorded at start
     * @param pendingJob current step job ID, including an archived job, or null when complete
     * @param failure archived failure for the current job, if one exists
     */
    public record Progress(UUID id, String type, String state, int completedSteps, int stepCount,
                           UUID pendingJob, Optional<QueueBackend.FailedJob> failure) {
        /**
         * Checks whether all steps have committed.
         *
         * @return whether the completed and total step counts match
         */
        public boolean completed() {
            return completedSteps == stepCount;
        }
    }

    /**
     * Persists a new run and enqueues its first step in one transaction.
     * Repeating a start with matching persisted inputs, step count, and retry
     * settings returns the existing ID.
     *
     * @param id caller-supplied workflow ID used to deduplicate starts
     * @param type registered workflow type
     * @param input initial workflow state
     * @param maxAttempts maximum number of attempts per step job
     * @param backoff nonnegative delay after a failed step with attempts remaining
     * @return the workflow ID
     * @throws IllegalArgumentException if the type or retry settings are invalid,
     * or the ID already identifies a different start request
     */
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

    /**
     * Creates a transactional step handler. Register it under {@link #JOB_TYPE}
     * on a worker using a {@link PostgresQueue} in the same database.
     *
     * @return handler that advances workflow step jobs
     */
    public QueueWorker.Handler handler() {
        return new PostgresQueue(sql).transactional(this::advance);
    }

    /**
     * Looks up persisted progress, including any archived failure for the pending
     * step. To retry an archived step, pass its job ID to {@link PostgresQueue#retry(UUID)}.
     *
     * @param id workflow run ID
     * @return persisted progress, or empty if the run does not exist
     */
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
