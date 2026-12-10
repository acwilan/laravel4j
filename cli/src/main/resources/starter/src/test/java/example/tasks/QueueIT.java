package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import io.github.acwilan.laravel4j.messaging.MailFake;
import io.github.acwilan.laravel4j.messaging.MailMessage;
import io.github.acwilan.laravel4j.messaging.Notification;
import io.github.acwilan.laravel4j.messaging.Notifications;
import io.github.acwilan.laravel4j.messaging.QueuedNotifications;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueueIT {
    private static final Duration LEASE = Duration.ofSeconds(90);
    private static final Duration BACKOFF = Duration.ofHours(1);

    @TempDir
    Path logs;

    private PostgresFixture fixture;
    private Database database;
    private PostgresQueue queue;

    @BeforeEach
    void migrate() throws Exception {
        fixture = new PostgresFixture(Settings.database(Environment.system()));
        var settings = fixture.settings();
        Flyway.configure().dataSource(settings.jdbcUrl(), settings.user(), settings.password()).load().migrate();
        database = new Database(settings, 4);
        queue = new PostgresQueue(database.sql());
    }

    @AfterEach
    void close() throws Exception {
        if (database != null) {
            database.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }

    @Test
    void deliversQueuedMailThroughTheSelectedChannel() throws Exception {
        // Given
        var mail = new MailFake();
        var notifications = new Notifications(Map.of("mail", Notifications.mail(mail),
                "other", notification -> { throw new AssertionError("Unexpected channel"); }));
        var worker = new QueueWorker(queue,
                Map.of(QueuedNotifications.JOB_TYPE, QueuedNotifications.handler(notifications)), LEASE);
        var delivery = new Notification("mail", "user@example.test", "Résumé", "First line\nSecond line");
        new QueuedNotifications(queue).dispatch(delivery, 2, BACKOFF);
        assertThat(mail.messages()).isEmpty();

        // When
        boolean worked = worker.workOne();

        // Then
        assertThat(worked).isTrue();
        assertThat(mail.messages()).containsExactly(new MailMessage(delivery.recipient(), delivery.subject(), delivery.body()));
        assertThat(queue.status().inFlight()).isZero();
        assertThat(queue.status().failed()).isZero();
    }

    @Test
    void packagedWorkerReportsNotificationFailure() throws Exception {
        // Given
        var notification = new Notification("missing", "user@example.test", "Subject", "Body");
        var jobId = new QueuedNotifications(queue).dispatch(notification, 1, BACKOFF);

        // When
        runApp("notification-failure", "queue:work", "--once");

        // Then
        var failed = queue.failedJob(jobId).orElseThrow();
        assertThat(failed.type()).isEqualTo(QueuedNotifications.JOB_TYPE);
        assertThat(failed.attempts()).isEqualTo(1);
        assertThat(failed.error()).isEqualTo(IllegalArgumentException.class.getName());
    }

    @Test
    void scheduleRunInvokesAnApplicationCommandAndDispatchesAJob() {
        // Given
        var settings = fixture.settings();
        var environment = new Environment(Map.of(
                "DB_URL", settings.jdbcUrl(), "DB_USER", settings.user(), "DB_PASSWORD", settings.password()));
        var output = new StringWriter();
        var errors = new StringWriter();
        var err = new PrintWriter(errors, true);
        var taskId = UUID.randomUUID();

        // When
        int status = Main.run(new String[]{"schedule:run"}, environment, new Prompts(null, err),
                new PrintWriter(output, true), err, (app, scheduler) -> {
                    scheduler.cron("command", "* * * * *", ZoneOffset.UTC,
                            () -> app.runScheduledCommand("help", "serve"));
                    scheduler.withoutOverlapping("job", "* * * * *", ZoneOffset.UTC, LEASE,
                            () -> app.dispatchScheduledJob("task.complete", taskId.toString(), 2, BACKOFF));
                });

        // Then
        assertThat(status).withFailMessage(errors::toString).isZero();
        assertThat(output.toString()).contains("--port");
        assertThat(queue.status().ready()).isEqualTo(1);
        var job = queue.poll(LEASE.toMillis()).reservation().orElseThrow().job();
        assertThat(job.type()).isEqualTo("task.complete");
        assertThat(job.payload()).isEqualTo(taskId.toString());
    }

    @Test
    void recoversAJobAfterThePackagedWorkerIsKilled() throws Exception {
        // Given
        var taskId = UUID.randomUUID();
        database.sql().execute("INSERT INTO tasks (id, title, completed) VALUES (?, 'Queued task', false)", taskId);
        UUID jobId;
        try (var producer = new Database(fixture.settings(), 1)) {
            jobId = new PostgresQueue(producer.sql()).dispatch("task.complete", taskId.toString(), 2, BACKOFF);
        }

        // When
        try (var lock = fixture.connect()) {
            lock.setAutoCommit(false);
            try (var statement = lock.prepareStatement("SELECT id FROM tasks WHERE id = ? FOR UPDATE")) {
                statement.setObject(1, taskId);
                statement.executeQuery().close();
            }
            var process = startApp("interrupted", "queue:work", "--once", "--lease-seconds", "3");
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                while (attempts(jobId) == 0 && process.isAlive() && System.nanoTime() < deadline) {
                    Thread.sleep(25);
                }
                assertThat(attempts(jobId)).withFailMessage(() -> readLog("interrupted")).isEqualTo(1);
            } finally {
                process.destroyForcibly();
                assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            }
            lock.rollback();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!leaseExpired(jobId) && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertThat(leaseExpired(jobId)).isTrue();
        var restarted = startApp("restarted", "queue:work", "--once");
        try {
            assertThat(restarted.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(restarted.exitValue()).withFailMessage(() -> readLog("restarted")).isZero();
        } finally {
            restarted.destroyForcibly();
        }

        // Then
        assertThat(database.sql().fetchOne("SELECT completed FROM tasks WHERE id = ?", taskId)
                .get("completed", Boolean.class)).isTrue();
        assertThat(database.sql().fetchOne("SELECT id FROM laravel4j_jobs WHERE id = ?", jobId)).isNull();
        assertThat(database.sql().fetchOne("SELECT id FROM laravel4j_failed_jobs WHERE id = ?", jobId)).isNull();
    }

    @Test
    void concurrentWorkerSkipsLiveLeaseAndRespectsBackoffAndAttemptLimit() throws Exception {
        // Given
        UUID id = queue.dispatch("test", "payload", 2, BACKOFF);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = worker(job -> {
            started.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for the competing worker");
            }
            throw new IllegalArgumentException();
        });
        var second = worker(job -> {
            assertThat(job.id()).isEqualTo(id);
            assertThat(job.attempt()).isEqualTo(2);
            throw new IllegalStateException();
        });

        // When
        try (var executor = Executors.newSingleThreadExecutor()) {
            var processing = executor.submit(first::workOne);
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(second.workOne()).isFalse();
            } finally {
                release.countDown();
            }
            assertThat(processing.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(database.sql().fetchOne("""
                SELECT available_at > statement_timestamp() + INTERVAL '59 minutes' AS waiting
                FROM laravel4j_jobs WHERE id = ?
                """, id).get("waiting", Boolean.class)).isTrue();
        assertThat(second.workOne()).isFalse();
        expire(id);
        assertThat(second.workOne()).isTrue();

        // Then
        assertThat(database.sql().fetchOne("SELECT id FROM laravel4j_jobs WHERE id = ?", id)).isNull();
        var failed = database.sql().fetchOne("SELECT payload, attempts, error FROM laravel4j_failed_jobs WHERE id = ?", id);
        assertThat(failed.get("payload")).isEqualTo("payload");
        assertThat(failed.get("attempts")).isEqualTo(2);
        assertThat(failed.get("error")).isEqualTo(IllegalStateException.class.getName());
    }

    @Test
    void expiredWorkerCannotAcknowledgeAReplacementAttempt() throws Exception {
        // Given
        UUID id = queue.dispatch("test", "payload", 2, BACKOFF);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = worker(job -> {
            started.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for a replacement lease");
            }
        });
        var second = worker(job -> {
            release.countDown();
            assertThat(job.attempt()).isEqualTo(2);
            throw new InterruptedException();
        });

        // When
        try (var executor = Executors.newSingleThreadExecutor()) {
            var processing = executor.submit(first::workOne);
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                expire(id);
                assertThatThrownBy(second::workOne).isInstanceOf(InterruptedException.class);
            } finally {
                release.countDown();
            }
            assertThat(processing.get(10, TimeUnit.SECONDS)).isTrue();
        }

        // Then
        assertThat(attempts(id)).isEqualTo(2);
        assertThat(second.workOne()).isFalse();
    }

    @Test
    void archivesAnInterruptedFinalAttemptAfterLeaseExpiry() throws Exception {
        // Given
        UUID id = queue.dispatch("test", "payload", 1, BACKOFF);
        assertThatThrownBy(() -> worker(job -> { throw new InterruptedException(); }).workOne())
                .isInstanceOf(InterruptedException.class);
        var replacement = worker(job -> { throw new AssertionError("No attempts should remain"); });
        expire(id);

        // When
        boolean archived = replacement.workOne();

        // Then
        assertThat(archived).isTrue();
        assertThat(database.sql().fetchOne("SELECT id FROM laravel4j_jobs WHERE id = ?", id)).isNull();
        assertThat(database.sql().fetchOne("SELECT error FROM laravel4j_failed_jobs WHERE id = ?", id).get("error"))
                .isEqualTo("Final attempt lease expired");
    }

    @Test
    void packagedCommandsListInspectAndRetryFailedJobs() throws Exception {
        // Given
        var id = queue.dispatch("unknown", "private payload", 1, Duration.ZERO);
        assertThat(worker(job -> {}).workOne()).isTrue();

        // When
        var status = runApp("status", "queue:status");
        var list = runApp("list", "queue:failed");
        var inspect = runApp("inspect", "queue:inspect", id.toString());
        var retry = runApp("retry", "queue:retry", id.toString());

        // Then
        assertThat(status).contains("Failed: 1");
        assertThat(list).contains(id.toString(), "unknown", "No registered handler").doesNotContain("private payload");
        assertThat(inspect).contains("Payload: private payload");
        assertThat(retry).contains("Requeued " + id);
        assertThat(queue.failedJob(id)).isEmpty();
        assertThat(queue.status().ready()).isEqualTo(1);
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void packagedWorkerFinishesItsCurrentJobAfterTerminationSignal() throws Exception {
        // Given
        var task = UUID.randomUUID();
        database.sql().execute("INSERT INTO tasks (id, title, completed) VALUES (?, 'Queued task', false)", task);
        var id = queue.dispatch("task.complete", task.toString(), 2, BACKOFF);

        // When
        UUID next;
        try (var lock = fixture.connect()) {
            lock.setAutoCommit(false);
            try (var statement = lock.prepareStatement("SELECT id FROM tasks WHERE id = ? FOR UPDATE")) {
                statement.setObject(1, task);
                statement.executeQuery().close();
            }
            var process = startApp("shutdown", "queue:work", "--poll-ms", "25");
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (attempts(id) == 0 && process.isAlive() && System.nanoTime() < deadline) {
                    Thread.sleep(25);
                }
                assertThat(attempts(id)).isEqualTo(1);
                next = queue.dispatch("task.complete", task.toString(), 2, BACKOFF);
                assertThat(process.toHandle().destroy()).isTrue();
                assertThat(process.waitFor(300, TimeUnit.MILLISECONDS)).isFalse();
                lock.rollback();
                assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
            } finally {
                process.destroyForcibly();
            }
        }

        // Then
        assertThat(database.sql().fetchOne("SELECT completed FROM tasks WHERE id = ?", task)
                .get("completed", Boolean.class)).isTrue();
        assertThat(database.sql().fetchOne("SELECT id FROM laravel4j_jobs WHERE id = ?", id)).isNull();
        assertThat(attempts(next)).isZero();
    }

    @Test
    void retriesFailuresRecordedBeforeQueueOperationsWereAdded() throws Exception {
        try (var old = new PostgresFixture(Settings.database(Environment.system()))) {
            // Given
            var settings = old.settings();
            var flyway = Flyway.configure().dataSource(settings.jdbcUrl(), settings.user(), settings.password());
            flyway.target("5").load().migrate();
            try (var database = new Database(settings, 1)) {
                var id = UUID.randomUUID();
                database.sql().execute("""
                        INSERT INTO laravel4j_failed_jobs (id, job_type, payload, attempts, error)
                        VALUES (?, 'legacy', 'old payload', 3, 'legacy failure')
                        """, id);
                flyway.target("latest").load().migrate();
                var upgraded = new PostgresQueue(database.sql());

                // When
                boolean retried = upgraded.retry(id);

                // Then
                assertThat(retried).isTrue();
                var active = database.sql().fetchSingle("SELECT * FROM laravel4j_jobs WHERE id = ?", id);
                assertThat(active.get("attempts", Integer.class)).isZero();
                assertThat(active.get("max_attempts", Integer.class)).isEqualTo(3);
                assertThat(active.get("backoff_ms", Long.class)).isZero();
                assertThat(active.get("payload", String.class)).isEqualTo("old payload");
            }
        }
    }

    private QueueWorker worker(QueueWorker.Handler handler) {
        return new QueueWorker(queue, Map.of("test", handler), LEASE);
    }

    private int attempts(UUID id) {
        return database.sql().fetchOne("SELECT attempts FROM laravel4j_jobs WHERE id = ?", id)
                .get("attempts", Integer.class);
    }

    private void expire(UUID id) {
        database.sql().execute("UPDATE laravel4j_jobs SET available_at = statement_timestamp() WHERE id = ?", id);
    }

    private boolean leaseExpired(UUID id) {
        return database.sql().fetchOne("""
                SELECT available_at <= statement_timestamp() AS expired FROM laravel4j_jobs WHERE id = ?
                """, id).get("expired", Boolean.class);
    }

    private String runApp(String label, String... args) throws Exception {
        var process = startApp(label, args);
        try {
            assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).withFailMessage(() -> readLog(label)).isZero();
            return readLog(label);
        } finally {
            process.destroyForcibly();
        }
    }

    private Process startApp(String label, String... options) throws Exception {
        var settings = fixture.settings();
        var args = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar", System.getProperty("app.jar")));
        args.addAll(List.of(options));
        var command = new ProcessBuilder(args);
        command.environment().put("QUEUE_BACKEND", "postgres");
        command.environment().put("DB_URL", settings.jdbcUrl());
        command.environment().put("DB_USER", settings.user());
        command.environment().put("DB_PASSWORD", settings.password());
        return command.redirectErrorStream(true).redirectOutput(logs.resolve(label).toFile()).start();
    }

    private String readLog(String label) {
        try {
            return Files.readString(logs.resolve(label));
        } catch (Exception exception) {
            return exception.toString();
        }
    }
}
