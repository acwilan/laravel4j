package io.github.acwilan.laravel4j.database.workflow;

import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
class PostgresWorkflowsTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static final String TYPE = "example:v1";
    private static final Duration LEASE = Duration.ofSeconds(30);
    private DatabaseSettings settings;

    @BeforeAll
    static void startPostgres() {
        POSTGRES.start();
    }

    @AfterAll
    static void stopPostgres() {
        POSTGRES.stop();
    }

    @BeforeEach
    void migrate() throws Exception {
        String schema = "workflow_" + UUID.randomUUID().toString().replace("-", "");
        var base = new DatabaseSettings(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (var admin = new Database(base, 1)) {
            admin.sql().execute("CREATE SCHEMA " + schema);
        }
        String separator = base.jdbcUrl().contains("?") ? "&" : "?";
        settings = new DatabaseSettings(base.jdbcUrl() + separator + "currentSchema=" + schema, base.user(), base.password());
        try (var database = new Database(settings, 1)) {
            var migrations = Path.of("../cli/src/main/resources/starter/src/main/resources/db/migration");
            database.sql().execute(Files.readString(migrations.resolve("V5__create_job_queue.sql")));
            database.sql().execute(Files.readString(migrations.resolve("V6__add_queue_operations.sql")));
            try (var schemaSql = PostgresWorkflows.class.getResourceAsStream("postgres.sql")) {
                database.sql().execute(new String(schemaSql.readAllBytes(), StandardCharsets.UTF_8));
            }
            database.sql().execute("CREATE TABLE effects (key text PRIMARY KEY)");
        }
    }

    @Test
    void resumesTheInterruptedStepWithItsOriginalKeyAfterRestart() throws Exception {
        // Given
        UUID id = UUID.randomUUID();
        var interruptedKey = new AtomicReference<String>();
        try (var database = new Database(settings, 2)) {
            var workflows = workflows(database, context -> context.state() + ":first", context -> {
                interruptedKey.set(context.idempotencyKey());
                context.transaction().execute("INSERT INTO effects VALUES (?)", context.idempotencyKey());
                throw new InterruptedException();
            });
            workflows.start(id, TYPE, "input", 2, Duration.ZERO);
            var worker = worker(database, workflows);
            assertThat(worker.workOne()).isTrue();
            assertThatThrownBy(worker::workOne).isInstanceOf(InterruptedException.class);
            var checkpoint = workflows.inspect(id).orElseThrow();
            assertThat(checkpoint.completedSteps()).isOne();
            assertThat(checkpoint.state()).isEqualTo("input:first");
            assertThat(database.sql().fetchValue("SELECT count(*) FROM effects")).isEqualTo(0L);
            expire(database, checkpoint.pendingJob());
        }

        try (var database = new Database(settings, 2)) {
            var workflows = workflows(database, context -> {
                throw new AssertionError("The completed step was replayed");
            }, context -> {
                assertThat(context.idempotencyKey()).isEqualTo(interruptedKey.get());
                context.transaction().execute("INSERT INTO effects VALUES (?)", context.idempotencyKey());
                return context.state() + ":second";
            });

            // When
            boolean worked = worker(database, workflows).workOne();

            // Then
            assertThat(worked).isTrue();
            var finished = workflows.inspect(id).orElseThrow();
            assertThat(finished.completed()).isTrue();
            assertThat(finished.state()).isEqualTo("input:first:second");
            assertThat(finished.pendingJob()).isNull();
            assertThat(finished.failure()).isEmpty();
            assertThat(database.sql().fetchValue("SELECT key FROM effects")).isEqualTo(interruptedKey.get());
            assertThat(new PostgresQueue(database.sql()).status().ready()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void exposesAndAllowsRetryOfTerminalFailures(boolean interrupted) throws Exception {
        try (var database = new Database(settings, 2)) {
            // Given
            var workflows = workflows(database, context -> context.state() + ":first", context -> {
                if (interrupted) {
                    throw new InterruptedException();
                }
                throw new IllegalArgumentException();
            });
            UUID id = workflows.start(UUID.randomUUID(), TYPE, "input", 1, Duration.ZERO);
            var worker = worker(database, workflows);
            assertThat(worker.workOne()).isTrue();
            UUID job = workflows.inspect(id).orElseThrow().pendingJob();

            // When
            if (interrupted) {
                assertThatThrownBy(worker::workOne).isInstanceOf(InterruptedException.class);
                expire(database, job);
            }
            assertThat(worker.workOne()).isTrue();

            // Then
            var failed = workflows.inspect(id).orElseThrow();
            assertThat(failed.completedSteps()).isOne();
            assertThat(failed.state()).isEqualTo("input:first");
            assertThat(failed.failure()).hasValueSatisfying(failure -> {
                assertThat(failure.id()).isEqualTo(job);
                assertThat(failure.attempts()).isOne();
                assertThat(failure.error()).isEqualTo(interrupted
                        ? "Final attempt lease expired" : IllegalArgumentException.class.getName());
            });

            // Given
            var replacement = workflows(database, context -> {
                throw new AssertionError("The completed step was replayed");
            }, PostgresWorkflows.Context::state);

            // When
            assertThat(new PostgresQueue(database.sql()).retry(job)).isTrue();
            assertThat(worker(database, replacement).workOne()).isTrue();

            // Then
            var completed = replacement.inspect(id).orElseThrow();
            assertThat(completed.completed()).isTrue();
            assertThat(completed.failure()).isEmpty();
        }
    }

    @Test
    void deduplicatesIdenticalStartsAndRejectsConflictingStarts() {
        try (var database = new Database(settings, 2)) {
            // Given
            var workflows = workflows(database, PostgresWorkflows.Context::state);
            UUID id = workflows.start(UUID.randomUUID(), TYPE, "input", 1, Duration.ZERO);

            // When
            UUID duplicate = workflows.start(id, TYPE, "input", 1, Duration.ZERO);

            // Then
            assertThat(duplicate).isEqualTo(id);
            assertThat(new PostgresQueue(database.sql()).status().ready()).isOne();
            assertThatThrownBy(() -> workflows.start(id, TYPE, "different", 1, Duration.ZERO))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void staleReservationCannotAdvanceTheWorkflow() throws Exception {
        try (var database = new Database(settings, 2)) {
            // Given
            var queue = new PostgresQueue(database.sql());
            var workflows = workflows(database, context -> context.state() + ":finished");
            UUID id = workflows.start(UUID.randomUUID(), TYPE, "input", 2, Duration.ZERO);
            var old = queue.poll(LEASE.toMillis()).reservation().orElseThrow();
            expire(database, old.job().id());
            var current = queue.poll(LEASE.toMillis()).reservation().orElseThrow();

            // When
            workflows.handler().handleReservation(old);

            // Then
            assertThat(workflows.inspect(id).orElseThrow().completedSteps()).isZero();

            // When
            workflows.handler().handleReservation(current);

            // Then
            assertThat(workflows.inspect(id).orElseThrow().completed()).isTrue();
        }
    }

    private static PostgresWorkflows workflows(Database database, PostgresWorkflows.Step... steps) {
        return new PostgresWorkflows(database.sql(), Map.of(TYPE, List.of(steps)));
    }

    private static QueueWorker worker(Database database, PostgresWorkflows workflows) {
        return new QueueWorker(new PostgresQueue(database.sql()),
                Map.of(PostgresWorkflows.JOB_TYPE, workflows.handler()), LEASE);
    }

    private static void expire(Database database, UUID job) {
        database.sql().execute("UPDATE laravel4j_jobs SET available_at = statement_timestamp() WHERE id = ?", job);
    }
}
