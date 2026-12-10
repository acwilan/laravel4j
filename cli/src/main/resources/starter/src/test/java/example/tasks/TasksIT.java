package example.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.messaging.MailFake;
import org.flywaydb.core.Flyway;
import org.jooq.Query;
import org.jooq.SQLDialect;
import org.jooq.conf.ParamType;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.CallbackExecuteListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static example.tasks.InertiaTestClient.assertRedirect;
import static example.tasks.InertiaTestClient.assertValidationError;
import static example.tasks.InertiaTestClient.page;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.fail;

final class TasksIT {
    private static final Pattern PORT = Pattern.compile("Listening on http://127\\.0\\.0\\.1:(\\d+)");

    @TempDir
    Path logs;

    private PostgresFixture database;

    @BeforeEach
    void prepareSchema() throws Exception {
        database = new PostgresFixture(Settings.database(Environment.system()));
        migrate(database.settings().jdbcUrl(), logs.resolve("migrate-initial.log"));
    }

    @AfterEach
    void dropSchema() throws Exception {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void servesTheExplicitlyRegisteredGreetingExtension() throws Exception {
        // Given
        try (var app = start("greeting-extension")) {
            // When
            var response = app.visit("/extensions/greeting");

            // Then
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("Hello from the greeting extension.");
        }
    }

    @Test
    void rendersThePackagedAboutPageAndServesItsStylesheet() throws Exception {
        // Given
        var stylesheetLink = Pattern.compile("href=\"(/assets/about-[a-zA-Z0-9_-]+\\.css)\"");
        try (var app = start("about-page")) {
            // When
            var page = app.visit("/about");
            var stylesheet = stylesheetLink.matcher(page.body());
            assertThat(stylesheet.find()).isTrue();
            var asset = app.visit(stylesheet.group(1));

            // Then
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.headers().firstValue("Content-Type")).hasValueSatisfying(
                    value -> assertThat(value).startsWith("text/html"));
            assertThat(page.body()).containsSubsequence(
                    "<!doctype html>", "<title>Tasks &amp; Laravel4j</title>",
                    "<main>", "<h1>Tasks &amp; Laravel4j</h1>", "</main>",
                    "<footer><a href=\"/tasks\">Open Tasks</a></footer>");
            assertThat(asset.statusCode()).isEqualTo(200);
            assertThat(asset.headers().firstValue("Content-Type")).hasValueSatisfying(
                    value -> assertThat(value).startsWith("text/css"));
            assertThat(asset.body()).contains("color-scheme");
        }
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void packagedWebAndWorkerStopIndependently() throws Exception {
        // Given
        var settings = database.settings();
        var workerLog = logs.resolve("independent-worker.log");
        var command = new ProcessBuilder(java(), "-jar", jar(), "queue:work", "--poll-ms", "25");
        command.environment().put("QUEUE_BACKEND", "postgres");
        command.environment().put("DB_URL", settings.jdbcUrl());
        try (var db = new Database(settings, 1); var web = start("independent-web")) {
            var taskId = UUID.randomUUID();
            db.sql().execute("INSERT INTO tasks (id, title, completed) VALUES (?, 'Queued task', false)", taskId);
            var queue = new PostgresQueue(db.sql());
            var worker = command.redirectErrorStream(true).redirectOutput(workerLog.toFile()).start();
            try {
                assertThat(web.visit("/health/ready").statusCode()).isEqualTo(200);

                // When
                assertThat(web.process.toHandle().destroy()).isTrue();
                assertThat(web.process.waitFor(10, TimeUnit.SECONDS)).isTrue();
                var jobId = queue.dispatch("task.complete", taskId.toString(), 1, Duration.ZERO);
                var deadline = Instant.now().plusSeconds(20);
                while (worker.isAlive() && Instant.now().isBefore(deadline)
                        && db.sql().fetchOne("SELECT id FROM laravel4j_jobs WHERE id = ?", jobId) != null) {
                    Thread.sleep(50);
                }
                try (var restartedWeb = start("restarted-web")) {
                    assertThat(worker.toHandle().destroy()).withFailMessage(() -> read(workerLog)).isTrue();
                    assertThat(worker.waitFor(10, TimeUnit.SECONDS)).isTrue();

                    // Then
                    assertThat(db.sql().fetchSingle("SELECT completed FROM tasks WHERE id = ?", taskId)
                            .get("completed", Boolean.class)).withFailMessage(() -> read(workerLog)).isTrue();
                    assertThat(restartedWeb.visit("/health/live").statusCode()).isEqualTo(200);
                    assertThat(restartedWeb.visit("/health/ready").statusCode()).isEqualTo(200);
                }
            } finally {
                stop(worker);
            }
        }
    }

    @Test
    void bindsOwnerAndLoadsOptionalCreationInOneQuery() throws Exception {
        // Given
        try (var app = start("creation-query"); var db = new Database(database.settings(), 2, SQLDialect.POSTGRES)) {
            String email = app.register();
            long owner = ownerId(email);
            var legacyId = new UUID(0, 1);
            var trackedId = new UUID(0, 2);
            var fixture = TaskFactory.forOwner(owner, "Same title");
            db.transaction(transaction -> {
                fixture.withId(legacyId).create(transaction);
                fixture.withId(trackedId).completed()
                        .createdAt(OffsetDateTime.parse("2025-06-01T14:30:00+02:00")).create(transaction);
            });
            List<Query> queries = new ArrayList<>();
            db.sql().configuration().setAppending(new CallbackExecuteListener().onExecuteStart(
                    context -> queries.add(context.query())));
            var tasks = new Tasks(db);

            // When
            var page = tasks.pageForOwner(owner, 1);

            // Then
            assertThat(page.tasks()).containsExactly(
                    new Tasks.ListedTask(legacyId, "Same title", false, null),
                    new Tasks.ListedTask(trackedId, "Same title", true, "2025-06-01T12:30:00Z"));
            assertThat(queries).singleElement().satisfies(query -> {
                assertThat(query.getSQL(ParamType.INDEXED)).contains("\"owner_id\" = ?");
                assertThat(query.getBindValues().getFirst()).isEqualTo(owner);
            });
        }
    }

    @Test
    void servesStablePageBoundariesWhenTitlesTie() throws Exception {
        // Given
        try (var app = start("page-boundaries")) {
            long owner = ownerId(app.register());
            try (var db = new Database(database.settings(), 1, SQLDialect.POSTGRES)) {
                var fixture = TaskFactory.forOwner(owner, "Same title");
                db.transaction(transaction -> {
                    for (int i = Tasks.PAGE_SIZE + 1; i > 0; i--) {
                        fixture.withId(new UUID(0, i)).create(transaction);
                    }
                });
            }

            // When
            var first = page(app.visit("/tasks").body()).path("props");
            var second = page(app.visit("/tasks?page=2").body()).path("props");

            // Then
            assertThat(first.path("tasks").size()).isEqualTo(Tasks.PAGE_SIZE);
            for (int i = 0; i < Tasks.PAGE_SIZE; i++) {
                assertThat(first.path("tasks").get(i).path("id").asText()).isEqualTo(new UUID(0, i + 1).toString());
            }
            assertThat(first.path("hasNextPage").asBoolean()).isTrue();
            assertThat(second.path("tasks").size()).isOne();
            assertThat(second.at("/tasks/0/id").asText()).isEqualTo(new UUID(0, Tasks.PAGE_SIZE + 1).toString());
            assertThat(second.path("pageNumber").asInt()).isEqualTo(2);
            assertThat(second.path("hasNextPage").asBoolean()).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "2147483648", "1&page=2"})
    void rejectsInvalidTaskPageNumbers(String pageNumber) throws Exception {
        // Given
        try (var app = start("invalid-page")) {
            app.register();

            // When
            var response = app.visit("/tasks?page=" + pageNumber);

            // Then
            assertThat(response.statusCode()).isEqualTo(400);
        }
    }

    @Test
    void redirectsAnEmptyLaterPage() throws Exception {
        // Given
        try (var app = start("empty-page")) {
            app.register();

            // When
            var response = app.visit("/tasks?page=2147483647");

            // Then
            assertThat(response.headers().firstValue("Location")).contains("/tasks");
        }
    }

    @Test
    void canApplyMigrationsAgain() throws Exception {
        // Given a migrated fixture schema
        Path log = logs.resolve("migrate-again.log");

        // When
        migrate(database.settings().jdbcUrl(), log);

        // Then
        assertThat(appliedMigrations()).isEqualTo(7);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reportsPendingOrAppliedMigrations(boolean migrated) throws Exception {
        // Given
        try (var fixture = new PostgresFixture(Settings.database(Environment.system()))) {
            String url = migrated ? database.settings().jdbcUrl() : fixture.settings().jdbcUrl();
            Path log = logs.resolve("migration-status.log");

            // When
            int exitCode = runCommand(url, log, "migrate:status");

            // Then
            String output = read(log);
            assertThat(exitCode).withFailMessage(() -> output).isZero();
            String state = migrated ? "Success" : "Pending";
            assertThat(output).containsPattern("(?m)^1\\s+" + state + "\\s+");
            assertThat(output).containsPattern("(?m)^7\\s+" + state + "\\s+");
            assertThat(output).doesNotContain(migrated ? "Pending" : "Success");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void validatesFreshAndMigratedSchemasWithoutApplyingMigrations(boolean migrated) throws Exception {
        // Given
        try (var fixture = new PostgresFixture(Settings.database(Environment.system()))) {
            var target = migrated ? database : fixture;
            Path log = logs.resolve("migration-validate.log");

            // When
            int exitCode = runCommand(target.settings().jdbcUrl(), log, "migrate:validate");

            // Then
            String output = read(log);
            assertThat(exitCode).withFailMessage(() -> output).isZero();
            assertThat(output).contains("Migration validation passed.");
            if (migrated) {
                assertThat(appliedMigrations()).isEqualTo(7);
            } else {
                try (var connection = fixture.connect(); var statement = connection.createStatement();
                     var result = statement.executeQuery("SELECT to_regclass('flyway_schema_history')")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString(1)).isNull();
                }
            }
        }
    }

    @Test
    void rejectsMigrationChecksumMismatch() throws Exception {
        // Given
        try (var connection = database.connect(); var statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(
                    "UPDATE flyway_schema_history SET checksum = checksum # 1 WHERE version = '1'")).isOne();
        }
        Path log = logs.resolve("migration-checksum.log");

        // When
        int exitCode = runCommand(database.settings().jdbcUrl(), log, "migrate:validate");

        // Then
        assertThat(exitCode).isEqualTo(1);
        assertThat(read(log)).contains("Migration checksum mismatch for migration version 1");
    }

    @Test
    void upgradesLegacyTasksWithoutGrantingAccessUntilAssigned() throws Exception {
        // Given a V1 schema with an existing completed task
        UUID id = UUID.randomUUID();
        String path = "/tasks/" + id;
        try (var fixture = new PostgresFixture(Settings.database(Environment.system()));
             var legacy = fixture.connect()) {
            var settings = fixture.settings();
            String url = settings.jdbcUrl();
            Flyway.configure().dataSource(url, settings.user(), settings.password()).target("1").load().migrate();
            try (var insert = legacy.prepareStatement("INSERT INTO tasks VALUES (?, 'Legacy task', true)")) {
                insert.setObject(1, id);
                insert.executeUpdate();
            }

            // When the operator upgrades, then assigns the task to one of two new accounts
            assertThat(runCommand(url, "upgrade", "migrate")).isZero();
            try (var app = start("upgraded", url); var other = new RunningApp(null, app.address)) {
                String owner = app.register();
                String otherEmail = other.register();
                var unassignedList = app.visit("/tasks");
                var unassignedRead = app.visit(path + "/edit");
                var unassignedUpdate = app.mutate("PATCH", path, Map.of("title", "Changed", "completed", false), true);
                var unassignedDelete = app.mutate("DELETE", path, Map.of(), true);
                int unknownAccount = runCommand(url, "unknown-account", "assign-task", id.toString(), "missing@example.test");
                int assigned = runCommand(url, "assign", "assign-task", id.toString(), owner);
                int reassigned = runCommand(url, "reassign", "assign-task", id.toString(), otherEmail);

                // Then the original data is visible only to the selected owner
                assertThat(page(unassignedList.body()).at("/props/tasks").isEmpty()).isTrue();
                assertThat(unassignedRead.statusCode()).isEqualTo(404);
                assertThat(unassignedUpdate.statusCode()).isEqualTo(404);
                assertThat(unassignedDelete.statusCode()).isEqualTo(404);
                assertThat(unknownAccount).isNotZero();
                assertThat(assigned).withFailMessage(() -> read(logs.resolve("assign.log"))).isZero();
                assertThat(reassigned).isNotZero();
                var task = findTask(app.visit("/tasks"), "Legacy task");
                assertThat(task.path("id").asText()).isEqualTo(id.toString());
                assertThat(task.path("completed").asBoolean()).isTrue();
                assertThat(page(other.visit("/tasks").body()).at("/props/tasks").isEmpty()).isTrue();
                assertThat(other.visit(path + "/edit").statusCode()).isEqualTo(404);
            }
        }
    }

    @Test
    void resetsPasswordOnceAndRevokesExistingSessions() throws Exception {
        // Given
        var mail = new MailSink();
        try (var app = startWithMail(mail);
             var owner = new RunningApp(null, app.port());
             var otherSession = new RunningApp(null, app.port());
             var guest = new RunningApp(null, app.port())) {
            String email = owner.register();
            mail.link("/verify-email");
            otherSession.authenticate("/sign-in", email);
            var known = guest.mutate("POST", "/forgot-password", Map.of("email", email), true);
            var sent = page(guest.visit("/forgot-password/sent").body()).at("/props/message");
            var unknown = guest.mutate("POST", "/forgot-password", Map.of("email", "unknown@example.test"), true);
            var unknownMessage = page(guest.visit("/forgot-password/sent").body()).at("/props/message");
            String token = mail.link("/reset-password");
            var input = Map.of("token", token, "password", "Replacement password");

            // When
            var reset = guest.mutate("POST", "/reset-password", input, true);
            var replay = guest.mutate("POST", "/reset-password", input, true);

            // Then
            assertThat(known.statusCode()).isEqualTo(unknown.statusCode());
            assertThat(known.headers().firstValue("Location")).contains("/forgot-password/sent")
                    .isEqualTo(unknown.headers().firstValue("Location"));
            assertThat(sent.asText()).startsWith("If an account exists");
            assertThat(unknownMessage).isEqualTo(sent);
            assertThat(reset.headers().firstValue("Location")).contains("/reset-password/complete");
            assertThat(replay.headers().firstValue("Location")).contains("/reset-password");
            assertInvalidLink(guest, "/reset-password");
            assertThat(owner.visit("/tasks").headers().firstValue("Location")).contains("/sign-in");
            assertThat(otherSession.visit("/tasks").headers().firstValue("Location")).contains("/sign-in");
            var oldLogin = guest.mutate("POST", "/sign-in", Map.of("email", email, "password", RunningApp.PASSWORD), true);
            assertThat(oldLogin.headers().firstValue("Location")).contains("/sign-in");
            var newLogin = guest.mutate("POST", "/sign-in", Map.of("email", email, "password", input.get("password")), true);
            assertThat(newLogin.headers().firstValue("Location")).contains("/tasks");
            assertThat(mail.fake.messages()).isEmpty();
        }
    }

    @Test
    void verifiesEmailOnce() throws Exception {
        // Given
        var mail = new MailSink();
        try (var app = startWithMail(mail);
             var owner = new RunningApp(null, app.port());
             var guest = new RunningApp(null, app.port())) {
            owner.register();
            String token = mail.link("/verify-email");
            assertThat(page(owner.visit("/email-status").body()).at("/props/mode").asText()).isEqualTo("resend");
            var wrongPurpose = guest.mutate("POST", "/reset-password", Map.of("token", token, "password", "wrong"), true);
            assertThat(wrongPurpose.headers().firstValue("Location")).contains("/reset-password");

            // When
            var verified = guest.mutate("POST", "/verify-email", Map.of("token", token), true);
            var replay = guest.mutate("POST", "/verify-email", Map.of("token", token), true);

            // Then
            assertThat(verified.headers().firstValue("Location")).contains("/verify-email/complete");
            assertThat(replay.headers().firstValue("Location")).contains("/verify-email");
            assertInvalidLink(guest, "/verify-email");
            assertThat(page(owner.visit("/email-status").body()).at("/props/message").asText()).isEqualTo("Email verified.");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/reset-password", "/verify-email"})
    void rejectsExpiredLinks(String path) throws Exception {
        // Given
        var mail = new MailSink();
        try (var app = startWithMail(mail);
             var owner = new RunningApp(null, app.port());
             var guest = new RunningApp(null, app.port())) {
            String email = owner.register();
            String token = mail.link("/verify-email");
            String purpose = "verify";
            if (path.equals("/reset-password")) {
                guest.mutate("POST", "/forgot-password", Map.of("email", email), true);
                token = mail.link(path);
                purpose = "reset";
            }
            try (var connection = database.connect();
                 var update = connection.prepareStatement("""
                         UPDATE laravel4j_account_links SET expires_at = CURRENT_TIMESTAMP - interval '1 second'
                         WHERE purpose = ? AND user_id = (SELECT id FROM laravel4j_users WHERE email = ?)
                         """)) {
                update.setString(1, purpose);
                update.setString(2, email);
                assertThat(update.executeUpdate()).isEqualTo(1);
            }

            // When
            var input = purpose.equals("reset") ? Map.of("token", token, "password", "Replacement password")
                    : Map.of("token", token);
            var denied = guest.mutate("POST", path, input, true);

            // Then
            assertThat(denied.headers().firstValue("Location")).contains(path);
            assertInvalidLink(guest, path);
            assertThat(page(owner.visit("/email-status").body()).at("/props/mode").asText()).isEqualTo("resend");
            guest.authenticate("/sign-in", email);
        }
    }

    @Test
    void rejectsTaskCreationWithoutCsrf() throws Exception {
        // Given
        try (RunningApp app = start("csrf")) {
            app.register();
            var input = Map.of("title", "Unprotected task", "completed", false);

            // When
            var denied = app.mutate("POST", "/tasks", input, false);

            // Then
            assertThat(denied.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void flashesValidationErrorsForOneVisit() throws Exception {
        // Given
        try (RunningApp app = start("validation")) {
            app.register();
            var input = Map.of("title", " ", "completed", false);

            // When the browser submits an invalid task and revisits the form
            var invalid = app.mutate("POST", "/tasks", input, true);
            var form = app.visit("/tasks/new");
            var nextVisit = app.visit("/tasks/new");

            // Then
            assertRedirect(invalid, 303, "/tasks/new");
            assertValidationError(form, "title", "Enter a title.");
            assertThat(page(nextVisit.body()).at("/props/errors").isEmpty()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void validatesTaskWithoutSavingOrDispatchingJobs(boolean editing) throws Exception {
        // Given
        try (var app = start("validate-only"); var db = new Database(database.settings(), 1)) {
            app.register();
            var existing = Map.of("title", "Existing task", "completed", false);
            assertRedirect(app.mutate("POST", "/tasks", existing, true), 303, "/tasks");
            String taskPath = "/tasks/" + findTask(app.visit("/tasks"), "Existing task").path("id").asText();
            String path = editing ? taskPath : "/tasks";
            String method = editing ? "PATCH" : "POST";
            String formPath = editing ? taskPath + "/edit" : "/tasks/new";
            var tasksBefore = db.sql().fetch("SELECT * FROM tasks");
            var creationsBefore = db.sql().fetch("SELECT * FROM task_creations");
            var jobsBefore = db.sql().fetch("SELECT * FROM laravel4j_jobs");

            // When the browser checks an invalid draft and then corrects it
            var invalid = app.client.validate(method, path, Map.of("title", " "), true);
            var valid = app.client.validate(method, path, Map.of("title", "  Corrected task  ", "completed", true), true);

            // Then
            assertThat(invalid.statusCode()).isEqualTo(422);
            assertThat(invalid.headers().firstValue("Location")).isEmpty();
            assertThat(page(invalid.body()).at("/errors/title/0").asText()).isEqualTo("Enter a title.");
            assertThat(page(invalid.body()).at("/errors/completed/0").asText()).isEqualTo("Choose a completion status.");
            assertThat(valid.statusCode()).isEqualTo(204);
            assertThat(valid.body()).isEmpty();
            assertThat(page(app.visit(formPath).body()).at("/props/errors").isEmpty()).isTrue();
            assertThat(db.sql().fetch("SELECT * FROM tasks")).isEqualTo(tasksBefore);
            assertThat(db.sql().fetch("SELECT * FROM task_creations")).isEqualTo(creationsBefore);
            assertThat(db.sql().fetch("SELECT * FROM laravel4j_jobs")).isEqualTo(jobsBefore);
        }
    }

    @Test
    void rejectsValidationWithoutCsrf() throws Exception {
        // Given
        try (var app = start("validate-csrf")) {
            app.register();

            // When
            var response = app.client.validate("POST", "/tasks", Map.of(), false);

            // Then
            assertThat(response.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void rejectsGuestValidationForTaskCreation() throws Exception {
        // Given
        try (var guest = start("validate-guest")) {
            // When
            var response = guest.client.validate("POST", "/tasks", Map.of(), true);

            // Then
            assertThat(response.statusCode()).isEqualTo(401);
        }
    }

    @Test
    void authenticatesTheSameAccountIndependentlyInTwoFixtures() throws Exception {
        // Given an authenticated browser with a task in the first fixture
        var settings = Settings.database(Environment.system());
        try (var first = start("first-fixture"); var secondFixture = new PostgresFixture(settings)) {
            String email = first.register();
            assertRedirect(first.client.submit("POST", "/tasks", Map.of("title", "First fixture task", "completed", false)), 303, "/tasks");
            migrate(secondFixture.settings().jdbcUrl(), logs.resolve("migrate-second.log"));
            try (var second = start("second-fixture", secondFixture.settings().jdbcUrl())) {
                // When another browser registers the same email in the second fixture
                second.authenticate("/register", email);

                // Then both browsers can access their own task list
                var secondList = second.visit("/tasks");
                assertThat(secondList.statusCode()).isEqualTo(200);
                assertThat(page(secondList.body()).at("/props/tasks").isEmpty()).isTrue();
                assertThat(findTask(first.visit("/tasks"), "First fixture task")).isNotNull();
            }
        }
    }

    @Test
    void rollsBackTaskWhenRecordingItsCreationFails() throws Exception {
        // Given a database that refuses creation records
        try (var connection = database.connect(); var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE task_creations ADD CHECK (false)");
        }
        try (var app = start("rollback")) {
            app.register();

            // When the authenticated request creates a task
            var result = app.mutate("POST", "/tasks", Map.of("title", "Rolled back", "completed", false), true);

            // Then neither write is visible
            assertThat(result.statusCode()).isEqualTo(500);
            assertThat(page(app.visit("/tasks").body()).at("/props/tasks").isEmpty()).isTrue();
            assertThat(recordedCreations()).isZero();
        }
    }

    @Test
    void concurrentRequestCannotSeeATaskBeforeItsCreationCommits() throws Exception {
        // Given two authenticated clients for the same account
        try (var writer = start("isolation"); var reader = new RunningApp(null, writer.address);
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            String email = writer.register();
            reader.authenticate("/sign-in", email);

            // When the second request reads while the first is blocked on its second write
            HttpResponse<String> beforeCommit;
            Future<HttpResponse<String>> created;
            try (var lock = database.connect(); var statement = lock.createStatement()) {
                lock.setAutoCommit(false);
                // SHARE blocks the insert while allowing the page query to read task_creations.
                statement.execute("LOCK TABLE task_creations IN SHARE MODE");
                created = executor.submit(() -> writer.mutate("POST", "/tasks",
                        Map.of("title", "Isolated task", "completed", false), true));
                awaitCreationWrite();
                beforeCommit = reader.visit("/tasks");
                lock.rollback();
            }
            var response = created.get(15, TimeUnit.SECONDS);

            // Then the overlapping request saw no task, and both writes committed
            assertThat(beforeCommit.statusCode()).isEqualTo(200);
            assertThat(page(beforeCommit.body()).at("/props/tasks").isEmpty()).isTrue();
            assertRedirect(response, 303, "/tasks");
            assertThat(findTask(reader.visit("/tasks"), "Isolated task")).isNotNull();
            assertThat(recordedCreations()).isEqualTo(1);
        }
    }

    @Test
    void managesATaskAcrossAProcessRestart() throws Exception {
        // Given
        String title = "Feature test " + UUID.randomUUID();
        String updated = title + " updated";
        String email;
        HttpResponse<String> created;
        JsonNode task;
        String id;

        // When a client creates a task, then edits and deletes it after restarting the app
        try (RunningApp app = start("first")) {
            email = app.register();
            created = app.mutate("POST", "/tasks", Map.of("title", title, "completed", false), true);
            task = findTask(app.visit("/tasks"), title);
            id = task.path("id").asText();
        }
        try (RunningApp app = start("second")) {
            app.authenticate("/sign-in", email);
            var persisted = findTask(app.visit("/tasks"), title);
            var edit = app.visit("/tasks/" + id + "/edit");
            var changed = app.mutate("PATCH", "/tasks/" + id, Map.of("title", updated, "completed", true), true);
            var edited = findTask(app.visit("/tasks"), updated);
            var deleted = app.mutate("DELETE", "/tasks/" + id, Map.of(), true);
            var missing = app.visit("/tasks/" + id + "/edit");
            var deletedAgain = app.mutate("DELETE", "/tasks/" + id, Map.of(), true);

            // Then
            assertThat(created.statusCode()).isEqualTo(303);
            assertThat(created.headers().firstValue("Location")).contains("/tasks");
            assertThat(id).isNotEmpty();
            assertThat(task.path("completed").asBoolean()).isFalse();
            assertThat(persisted.path("id").asText()).isEqualTo(id);
            assertThat(page(edit.body()).at("/props/task/title").asText()).isEqualTo(title);
            assertThat(changed.statusCode()).isEqualTo(303);
            assertThat(edited.path("completed").asBoolean()).isTrue();
            assertThat(deleted.statusCode()).isEqualTo(303);
            assertThat(missing.statusCode()).isEqualTo(404);
            assertThat(deletedAgain.statusCode()).isEqualTo(404);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deniesTaskAccessToGuestsAndOtherUsers(boolean signedIn) throws Exception {
        // Given an owned task and an independent browser session
        try (RunningApp owner = start("owner"); RunningApp visitor = start("visitor")) {
            owner.register();
            String title = "Private " + UUID.randomUUID();
            var input = Map.of("title", title, "completed", false);
            assertThat(owner.mutate("POST", "/tasks", input, true).statusCode()).isEqualTo(303);
            String path = "/tasks/" + findTask(owner.visit("/tasks"), title).path("id").asText();
            String visitorTitle = "Visitor task " + UUID.randomUUID();
            if (signedIn) {
                visitor.register();
                assertThat(visitor.mutate("POST", "/tasks", Map.of("title", visitorTitle, "completed", false), true)
                        .statusCode()).isEqualTo(303);
            }

            // When the visitor requests the task list and attempts to read and mutate the task
            var list = visitor.visit("/tasks");
            var read = visitor.visit(path + "/edit");
            var update = visitor.mutate("PATCH", path, Map.of("title", "Unauthorized update", "completed", true), true);
            var validation = visitor.client.validate("PATCH", path, Map.of(), true);
            var delete = visitor.mutate("DELETE", path, Map.of(), true);

            // Then
            if (signedIn) {
                assertThat(list.statusCode()).isEqualTo(200);
                assertThat(page(list.body()).at("/props/tasks").size()).isEqualTo(1);
                String visitorPath = "/tasks/" + findTask(list, visitorTitle).path("id").asText();
                assertThat(owner.visit(visitorPath + "/edit").statusCode()).isEqualTo(404);
                assertThat(owner.mutate("PATCH", visitorPath, input, true).statusCode()).isEqualTo(404);
                assertThat(owner.mutate("DELETE", visitorPath, Map.of(), true).statusCode()).isEqualTo(404);
                assertThat(visitor.mutate("PATCH", visitorPath, Map.of("title", visitorTitle, "completed", true), true)
                        .statusCode()).isEqualTo(303);
                assertThat(findTask(visitor.visit("/tasks"), visitorTitle).path("completed").asBoolean()).isTrue();
                assertThat(visitor.mutate("DELETE", visitorPath, Map.of(), true).statusCode()).isEqualTo(303);
            } else {
                assertThat(list.statusCode()).isEqualTo(303);
                assertThat(list.headers().firstValue("Location")).contains("/sign-in");
            }
            assertThat(read.statusCode()).isEqualTo(404);
            assertThat(update.statusCode()).isEqualTo(404);
            assertThat(validation.statusCode()).isEqualTo(404);
            assertThat(delete.statusCode()).isEqualTo(404);
            assertThat(findTask(owner.visit("/tasks"), title).path("completed").asBoolean()).isFalse();
        }
    }

    @Test
    void seedsDeterministicTasksForTheSelectedAccount() throws Exception {
        // Given
        String email = "seed@example.test";
        String url = database.settings().jdbcUrl();
        try (var app = start("seed-owner"); var db = new Database(database.settings(), 1, SQLDialect.POSTGRES)) {
            app.authenticate("/register", email);
            long owner = ownerId(email);
            long otherOwner = ownerId(app.register());
            var tasks = new Tasks(db);

            // When
            int exit = runCommand(url, "seed", "db:seed", " SEED@example.test ");

            // Then
            assertThat(exit).withFailMessage(() -> read(logs.resolve("seed.log"))).isZero();
            var seeded = tasks.pageForOwner(owner, 1).tasks();
            assertThat(seeded).containsExactly(
                    new Tasks.ListedTask(UUID.fromString("38a72557-af67-3747-9e3f-cd383f20f6b9"),
                            "Create a Tasks account", true, "2025-01-01T00:00:00Z"),
                    new Tasks.ListedTask(UUID.fromString("7adf2bee-a402-38a8-82a7-3d5cc946559e"),
                            "Review the Tasks starter", false, "2025-01-01T00:00:00Z"));
            assertThat(tasks.forOwner(otherOwner)).isEmpty();
        }
    }

    @Test
    void rerunsSeedWithoutDuplicatingTasksOrOverwritingEdits() throws Exception {
        // Given
        try (var app = start("seed-rerun"); var db = new Database(database.settings(), 1, SQLDialect.POSTGRES)) {
            String email = app.register();
            String url = database.settings().jdbcUrl();
            assertThat(runCommand(url, "seed-first", "db:seed", email)).isZero();
            long owner = ownerId(email);
            var tasks = new Tasks(db);
            var id = tasks.forOwner(owner).getFirst().id();
            assertThat(tasks.update(id, owner, new TaskInput("Edited demo task", false))).isTrue();
            var before = tasks.pageForOwner(owner, 1).tasks();

            // When
            int exit = runCommand(url, "seed-again", "db:seed", email);

            // Then
            assertThat(exit).withFailMessage(() -> read(logs.resolve("seed-again.log"))).isZero();
            assertThat(tasks.pageForOwner(owner, 1).tasks()).isEqualTo(before);
        }
    }

    @Test
    void refusesToSeedAnUnknownAccount() throws Exception {
        // Given
        String url = database.settings().jdbcUrl();
        Path log = logs.resolve("seed-unknown.log");

        // When
        int exit = runCommand(url, log, "db:seed", "missing@example.test");

        // Then
        assertThat(exit).isNotZero();
        assertThat(read(log)).contains("Seed account does not exist.");
        assertThat(recordedCreations()).isZero();
    }

    @Test
    void taskFactoryRequiresAnExistingOwner() {
        // Given
        try (var db = new Database(database.settings(), 1, SQLDialect.POSTGRES)) {
            var fixture = TaskFactory.forOwner(-1, "Orphan task");

            // When
            var failure = catchThrowableOfType(DataAccessException.class,
                    () -> db.transaction(fixture::create));

            // Then
            assertThat(failure).isNotNull();
            assertThat(failure.sqlState()).isEqualTo("23503");
        }
    }

    private long ownerId(String email) throws Exception {
        try (var connection = database.connect();
             var account = connection.prepareStatement("SELECT id FROM laravel4j_users WHERE email = ?")) {
            account.setString(1, email);
            try (var user = account.executeQuery()) {
                assertThat(user.next()).isTrue();
                return user.getLong(1);
            }
        }
    }

    private static void assertInvalidLink(RunningApp guest, String path) throws Exception {
        assertThat(page(guest.visit(path).body()).at("/props/errors/token").asText())
                .isEqualTo("This link is invalid or has expired.");
    }

    private Application startWithMail(MailSink mail) throws Exception {
        var database = new DatabaseProvider(this.database.settings(), 2);
        return Application.start("127.0.0.1", 0,
                List.of(database, new WebProvider(database, "https://tasks.example.test", mail.fake)));
    }

    private static final class MailSink {
        private final MailFake fake = new MailFake();

        String link(String path) throws InterruptedException {
            var body = fake.poll(Duration.ofSeconds(5)).orElseGet(() -> fail("Expected account email")).body();
            var prefix = "https://tasks.example.test" + path + "#";
            return body.lines().filter(line -> line.startsWith(prefix)).findFirst()
                    .map(line -> URI.create(line).getFragment())
                    .orElseGet(() -> fail("Expected an account link at " + path));
        }
    }

    private static JsonNode findTask(HttpResponse<String> response, String title) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        for (JsonNode task : page(response.body()).at("/props/tasks")) {
            if (task.path("title").asText().equals(title)) {
                return task;
            }
        }
        return fail("Task missing from page: %s", title);
    }

    private void awaitCreationWrite() throws Exception {
        try (var connection = database.connect(); var statement = connection.createStatement()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            do {
                try (var result = statement.executeQuery("""
                        SELECT 1 FROM pg_locks
                        WHERE relation = 'task_creations'::regclass
                          AND mode = 'RowExclusiveLock' AND NOT granted
                        """)) {
                    if (result.next()) {
                        return;
                    }
                }
                Thread.sleep(20);
            } while (System.nanoTime() < deadline);
        }
        fail("Task creation did not reach its second write");
    }

    private int recordedCreations() throws Exception {
        try (var connection = database.connect(); var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT count(*) FROM task_creations")) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }

    private int appliedMigrations() throws Exception {
        try (var connection = database.connect();
             var statement = connection.createStatement();
             var result = statement.executeQuery("select count(*) from flyway_schema_history where success")) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }

    private static void migrate(String url, Path log) throws Exception {
        assertThat(runCommand(url, log, "migrate")).withFailMessage(() -> read(log)).isZero();
    }

    private int runCommand(String url, String label, String... args) throws Exception {
        return runCommand(url, logs.resolve(label + ".log"), args);
    }

    private static int runCommand(String url, Path log, String... args) throws Exception {
        var commandLine = new ArrayList<>(List.of(java(), "-jar", jar()));
        commandLine.addAll(List.of(args));
        var command = new ProcessBuilder(commandLine).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().put("DB_URL", url);
        // Database commands do not use the web server pool settings.
        command.environment().put("DB_POOL_SIZE", "unused-by-cli");
        Process process = command.start();
        try {
            assertThat(process.waitFor(45, TimeUnit.SECONDS)).withFailMessage(() -> read(log)).isTrue();
            return process.exitValue();
        } finally {
            stop(process);
        }
    }

    private RunningApp start(String label) throws Exception {
        return start(label, database.settings().jdbcUrl());
    }

    private RunningApp start(String label, String url) throws Exception {
        Path log = logs.resolve("serve-" + label + ".log");
        var command = new ProcessBuilder(java(), "-jar", jar()).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().put("DB_URL", url);
        command.environment().put("HTTP_HOST", "127.0.0.1");
        command.environment().put("HTTP_PORT", "0");
        command.environment().put("DB_POOL_SIZE", "2");
        Process process = command.start();
        try {
            Instant deadline = Instant.now().plusSeconds(30);
            while (process.isAlive() && Instant.now().isBefore(deadline)) {
                var address = PORT.matcher(Files.readString(log));
                if (address.find()) {
                    return new RunningApp(process, Integer.parseInt(address.group(1)));
                }
                Thread.sleep(100);
            }
            return fail("Packaged app failed to start:%n%s", read(log));
        } catch (Exception | AssertionError failure) {
            stop(process);
            throw failure;
        }
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String jar() {
        String jar = System.getProperty("app.jar");
        assertThat(jar).as("JAR path from the feature-tests Maven profile").isNotNull();
        return jar;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (Exception exception) {
            return exception.toString();
        }
    }

    private static void stop(Process process) throws InterruptedException {
        if (process.isAlive()) {
            process.destroy();
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private static final class RunningApp implements AutoCloseable {
        private final Process process;
        private final String address;
        private final InertiaTestClient client;
        private static final String PASSWORD = "Generated test password";

        RunningApp(Process process, int port) throws Exception {
            this(process, "http://127.0.0.1:" + port);
        }

        RunningApp(Process process, String address) throws Exception {
            this.process = process;
            this.address = address;
            client = new InertiaTestClient(URI.create(address));
            try {
                client.open("/sign-in");
            } catch (Exception | AssertionError failure) {
                client.close();
                throw failure;
            }
        }

        @Override
        public void close() throws InterruptedException {
            try (client) {
                if (process != null) {
                    stop(process);
                }
            }
        }

        String register() throws Exception {
            String email = UUID.randomUUID() + "@example.test";
            authenticate("/register", email);
            return email;
        }

        void authenticate(String path, String email) throws Exception {
            var response = client.submit("POST", path, Map.of("email", email, "password", PASSWORD));
            assertRedirect(response, 303, "/tasks");
            assertThat(visit("/tasks").statusCode()).isEqualTo(200);
        }

        HttpResponse<String> visit(String path) throws Exception {
            return client.visit(path);
        }

        HttpResponse<String> mutate(String method, String path, Map<String, ?> data, boolean csrf) throws Exception {
            return client.submit(method, path, data, csrf);
        }
    }
}
