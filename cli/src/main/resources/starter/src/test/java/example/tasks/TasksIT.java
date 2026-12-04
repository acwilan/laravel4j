package example.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.core.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
import java.util.Map;
import java.util.UUID;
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
        assertThat(appliedMigrations()).isEqualTo(1);
    }

    @Test
    void rejectsTaskCreationWithoutCsrf() throws Exception {
        // Given
        try (RunningApp app = start("csrf")) {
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
        HttpResponse<String> created;
        JsonNode task;
        String id;

        // When a client creates a task, then edits and deletes it after restarting the app
        try (RunningApp app = start("first")) {
            created = app.mutate("POST", "/tasks", Map.of("title", title, "completed", false), true);
            task = findTask(app.visit("/tasks"), title);
            id = task.path("id").asText();
        }
        try (RunningApp app = start("second")) {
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
             var result = statement.executeQuery("select count(*) from flyway_schema_history where version = '1' and success")) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }

    private static void migrate(Path log) throws Exception {
        Process process = new ProcessBuilder(java(), "-jar", jar(), "migrate")
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(45, TimeUnit.SECONDS)).as("migration completed within 45 seconds").isTrue();
            assertThat(process.exitValue()).withFailMessage(() -> read(log)).isZero();
        } finally {
            stop(process);
        }
    }

    private RunningApp start(String label) throws Exception {
        Path log = logs.resolve("serve-" + label + ".log");
        var command = new ProcessBuilder(java(), "-jar", jar()).redirectErrorStream(true).redirectOutput(log.toFile());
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
        private final String token;

        RunningApp(Process process, int port) throws Exception {
            this.process = process;
            this.address = "http://127.0.0.1:" + port;
            try {
                var response = send(request("/tasks").build());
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

        @Override
        public void close() throws InterruptedException {
            try (client) {
                stop(process);
            }
        }
    }
}
