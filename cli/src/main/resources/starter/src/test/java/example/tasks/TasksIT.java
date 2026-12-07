package example.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.core.Json;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

final class TasksIT {
    private static final Pattern PORT = Pattern.compile("Listening on http://127\\.0\\.0\\.1:(\\d+)");
    private static final Pattern INITIAL_PAGE = Pattern.compile("data-page=\"app\">(.*?)</script>");

    @TempDir
    Path logs;

    @BeforeAll
    static void prepareSchema(@TempDir Path migrationLogs) throws Exception {
        migrate(migrationLogs.resolve("migrate-initial.log"));
    }

    @Test
    void canApplyMigrationsAgain() throws Exception {
        // Given the schema migrated in prepareSchema
        Path log = logs.resolve("migrate-again.log");

        // When
        migrate(log);

        // Then
        assertThat(appliedMigrations()).isEqualTo(3);
    }

    @Test
    void upgradesLegacyTasksWithoutGrantingAccessUntilAssigned() throws Exception {
        // Given a V1 schema with an existing completed task
        var database = Settings.Database.from(Environment.system());
        String schema = "legacy_" + UUID.randomUUID().toString().replace("-", "");
        String url = database.jdbcUrl() + (database.jdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema;
        UUID id = UUID.randomUUID();
        String path = "/tasks/" + id;
        try (var admin = DriverManager.getConnection(database.jdbcUrl(), database.user(), database.password());
             var schemaSql = admin.createStatement()) {
            schemaSql.execute("CREATE SCHEMA " + schema);
            try (var legacy = DriverManager.getConnection(url, database.user(), database.password())) {
                Flyway.configure().dataSource(url, database.user(), database.password()).target("1").load().migrate();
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
            } finally {
                schemaSql.execute("DROP SCHEMA " + schema + " CASCADE");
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
            assertThat(mail.messages).isEmpty();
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
            var db = Settings.Database.from(Environment.system());
            try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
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
            assertThat(invalid.statusCode()).isEqualTo(303);
            assertThat(invalid.headers().firstValue("Location")).contains("/tasks/new");
            assertThat(page(form.body()).at("/props/errors/title").asText()).isEqualTo("Enter a title.");
            assertThat(page(nextVisit.body()).at("/props/errors").isEmpty()).isTrue();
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
            assertThat(delete.statusCode()).isEqualTo(404);
            assertThat(findTask(owner.visit("/tasks"), title).path("completed").asBoolean()).isFalse();
        }
    }

    private static void assertInvalidLink(RunningApp guest, String path) throws Exception {
        assertThat(page(guest.visit(path).body()).at("/props/errors/token").asText())
                .isEqualTo("This link is invalid or has expired.");
    }

    private static Application startWithMail(MailSink mail) throws Exception {
        var database = new DatabaseProvider(Settings.Database.from(Environment.system()), 2);
        return Application.start("127.0.0.1", 0,
                List.of(database, new WebProvider(database, "https://tasks.example.test", mail)));
    }

    private static final class MailSink implements Mailer {
        private final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

        @Override
        public void send(String recipient, String subject, String body) {
            messages.add(body);
        }

        String link(String path) throws InterruptedException {
            var body = messages.poll(5, TimeUnit.SECONDS);
            if (body == null) {
                return fail("Expected account email");
            }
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

    private static int appliedMigrations() throws Exception {
        var database = Settings.Database.from(Environment.system());
        try (var connection = DriverManager.getConnection(database.jdbcUrl(), database.user(), database.password());
             var statement = connection.createStatement();
             var result = statement.executeQuery("select count(*) from flyway_schema_history where version in ('1', '2', '3') and success")) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }

    private static void migrate(Path log) throws Exception {
        assertThat(runCommand(null, log, "migrate")).withFailMessage(() -> read(log)).isZero();
    }

    private int runCommand(String url, String label, String... args) throws Exception {
        return runCommand(url, logs.resolve(label + ".log"), args);
    }

    private static int runCommand(String url, Path log, String... args) throws Exception {
        var commandLine = new ArrayList<>(List.of(java(), "-jar", jar()));
        commandLine.addAll(List.of(args));
        var command = new ProcessBuilder(commandLine).redirectErrorStream(true).redirectOutput(log.toFile());
        if (url != null) {
            command.environment().put("DB_URL", url);
        }
        Process process = command.start();
        try {
            assertThat(process.waitFor(45, TimeUnit.SECONDS)).withFailMessage(() -> read(log)).isTrue();
            return process.exitValue();
        } finally {
            stop(process);
        }
    }

    private RunningApp start(String label) throws Exception {
        return start(label, null);
    }

    private RunningApp start(String label, String url) throws Exception {
        Path log = logs.resolve("serve-" + label + ".log");
        var command = new ProcessBuilder(java(), "-jar", jar()).redirectErrorStream(true).redirectOutput(log.toFile());
        if (url != null) {
            command.environment().put("DB_URL", url);
        }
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

    private static JsonNode page(String body) throws Exception {
        return Json.read(body.getBytes(StandardCharsets.UTF_8), JsonNode.class);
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
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        private final String version;
        private String token;
        private static final String PASSWORD = "Generated test password";

        RunningApp(Process process, int port) throws Exception {
            this(process, "http://127.0.0.1:" + port);
        }

        RunningApp(Process process, String address) throws Exception {
            this.process = process;
            this.address = address;
            try {
                var response = send(request("/sign-in").build());
                assertThat(response.statusCode()).withFailMessage(response::body).isEqualTo(200);
                var match = INITIAL_PAGE.matcher(response.body());
                assertThat(match.find()).withFailMessage(response::body).isTrue();
                JsonNode initial = page(match.group(1));
                version = initial.path("version").asText();
                token = initial.at("/props/csrfToken").asText();
                assertThat(version).isNotEmpty();
                assertThat(token).isNotEmpty();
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
            var response = mutate("POST", path, Map.of("email", email, "password", PASSWORD), true);
            assertThat(response.statusCode()).withFailMessage(response::body).isEqualTo(303);
            assertThat(response.headers().firstValue("Location")).contains("/tasks");
            token = page(visit("/tasks").body()).at("/props/csrfToken").asText();
        }

        HttpResponse<String> visit(String path) throws Exception {
            return send(inertia(path).build());
        }

        HttpResponse<String> mutate(String method, String path, Map<String, ?> data, boolean csrf) throws Exception {
            var request = inertia(path).method(method, HttpRequest.BodyPublishers.ofString(Json.write(data)))
                    .header("Content-Type", "application/json");
            if (csrf) {
                request.header("X-CSRF-Token", token);
            }
            return send(request.build());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create(address + path)).timeout(Duration.ofSeconds(10));
        }

        private HttpRequest.Builder inertia(String path) {
            return request(path).header("X-Inertia", "true").header("X-Inertia-Version", version);
        }

        private HttpResponse<String> send(HttpRequest request) throws Exception {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
