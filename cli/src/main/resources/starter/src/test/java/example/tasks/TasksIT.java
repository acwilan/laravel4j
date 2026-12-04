package example.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Json;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TasksIT {
    private static final Pattern PORT = Pattern.compile("Listening on http://127\\.0\\.0\\.1:(\\d+)");
    private static final Pattern INITIAL_PAGE = Pattern.compile("data-page=\"app\">(.*?)</script>");

    @TempDir
    Path logs;

    @Test
    void migratesAndPersistsTasksAcrossAProcessRestart() throws Exception {
        migrate("first");
        migrate("second");
        assertOneAppliedMigration();

        String title = "Feature test " + UUID.randomUUID();
        String id;
        try (RunningApp app = start("first")) {
            assertEquals(404, app.visit("/tasks/" + UUID.randomUUID() + "/edit").statusCode());

            var denied = app.mutate("POST", "/tasks", Map.of("title", title, "completed", false), false);
            assertEquals(403, denied.statusCode());
            var invalid = app.mutate("POST", "/tasks", Map.of("title", " ", "completed", false), true);
            assertEquals(303, invalid.statusCode());
            assertEquals("/tasks/new", invalid.headers().firstValue("Location").orElseThrow());
            var form = app.visit("/tasks/new");
            assertEquals("Enter a title.", page(form.body()).at("/props/errors/title").asText());
            assertTrue(page(app.visit("/tasks/new").body()).at("/props/errors").isEmpty());

            var created = app.mutate("POST", "/tasks", Map.of("title", title, "completed", false), true);
            assertEquals(303, created.statusCode());
            assertEquals("/tasks", created.headers().firstValue("Location").orElseThrow());
            JsonNode task = findTask(app.visit("/tasks"), title);
            id = task.path("id").asText();
            assertFalse(id.isEmpty());
            assertFalse(task.path("completed").asBoolean());
        }

        try (RunningApp app = start("second")) {
            assertEquals(id, findTask(app.visit("/tasks"), title).path("id").asText());
            var edit = app.visit("/tasks/" + id + "/edit");
            assertEquals(title, page(edit.body()).at("/props/task/title").asText());

            String updated = title + " updated";
            var changed = app.mutate("PATCH", "/tasks/" + id, Map.of("title", updated, "completed", true), true);
            assertEquals(303, changed.statusCode());
            assertTrue(findTask(app.visit("/tasks"), updated).path("completed").asBoolean());
            assertEquals(303, app.mutate("DELETE", "/tasks/" + id, Map.of(), true).statusCode());
            assertEquals(404, app.visit("/tasks/" + id + "/edit").statusCode());
            assertEquals(404, app.mutate("DELETE", "/tasks/" + id, Map.of(), true).statusCode());
        }
    }

    private static JsonNode findTask(HttpResponse<String> response, String title) throws Exception {
        assertEquals(200, response.statusCode());
        for (JsonNode task : page(response.body()).at("/props/tasks")) {
            if (task.path("title").asText().equals(title)) {
                return task;
            }
        }
        throw new AssertionError("Task missing from page: " + title);
    }

    private static void assertOneAppliedMigration() throws Exception {
        Settings settings = Settings.fromEnvironment();
        try (var connection = DriverManager.getConnection(settings.jdbcUrl(), settings.dbUser(), settings.dbPassword());
             var statement = connection.createStatement();
             var result = statement.executeQuery("select count(*) from flyway_schema_history where version = '1' and success")) {
            assertTrue(result.next());
            assertEquals(1, result.getInt(1));
        }
    }

    private void migrate(String label) throws Exception {
        Path log = logs.resolve("migrate-" + label + ".log");
        Process process = new ProcessBuilder(java(), "-jar", jar(), "migrate")
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), () -> "Migration timed out. See " + log);
            assertEquals(0, process.exitValue(), () -> read(log));
        } finally {
            stop(process);
        }
    }

    private RunningApp start(String label) throws Exception {
        Path log = logs.resolve("serve-" + label + ".log");
        var command = new ProcessBuilder(java(), "-jar", jar()).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().put("HTTP_HOST", "127.0.0.1");
        command.environment().put("HTTP_PORT", "0");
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
            throw new AssertionError("Packaged app failed to start:\n" + read(log));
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
        assertNotNull(jar, "Run this test through the feature-tests Maven profile");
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
                assertEquals(200, response.statusCode(), response.body());
                var match = INITIAL_PAGE.matcher(response.body());
                assertTrue(match.find(), response.body());
                JsonNode initial = page(match.group(1));
                version = initial.path("version").asText();
                token = initial.at("/props/csrfToken").asText();
                assertFalse(version.isEmpty());
                assertFalse(token.isEmpty());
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
