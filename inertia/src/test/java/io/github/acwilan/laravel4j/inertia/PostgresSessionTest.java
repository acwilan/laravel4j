package io.github.acwilan.laravel4j.inertia;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "SESSION_TEST_DB_URL", matches = ".+")
final class PostgresSessionTest {
    private final PGSimpleDataSource database = new PGSimpleDataSource();

    PostgresSessionTest() {
        database.setURL(System.getenv("SESSION_TEST_DB_URL"));
        database.setUser(System.getenv("DB_USER"));
        database.setPassword(System.getenv("DB_PASSWORD"));
    }

    @Test
    void sharesCsrfAndFlashAcrossInstances() throws Exception {
        // Given
        try (var first = start(); var second = start(); var client = HttpClient.newHttpClient()) {
            var initial = send(client, first, "/", null, null);
            String cookie = cookie(initial);
            String token = token(initial);

            // When
            var missing = send(client, second, "/submit", cookie, null);
            var wrong = send(client, second, "/submit", cookie, "incorrect");
            var accepted = send(client, second, "/submit", cookie, token);
            var flashed = send(client, first, "/", cookie, null);
            var consumed = send(client, second, "/", cookie, null);

            // Then
            assertThat(missing.statusCode()).isEqualTo(403);
            assertThat(wrong.statusCode()).isEqualTo(403);
            assertThat(accepted.statusCode()).isEqualTo(303);
            assertThat(flashed.body()).contains("Enter a title.");
            assertThat(consumed.body()).doesNotContain("Enter a title.");
        }
    }

    @Test
    void renewsAndInvalidatesAcrossInstances() throws Exception {
        // Given
        try (var first = start(); var second = start(); var client = HttpClient.newHttpClient()) {
            var initial = send(client, first, "/", null, null);
            String original = cookie(initial);
            String token = token(initial);

            // When
            var renewed = send(client, second, "/renew", original, token);
            String replacement = cookie(renewed);
            var stale = send(client, first, "/submit", original, token);
            var logout = send(client, first, "/logout", replacement, token);
            var loggedOut = send(client, second, "/submit", replacement, token);

            // Then
            assertThat(renewed.statusCode()).isEqualTo(204);
            assertThat(replacement).isNotEqualTo(original);
            assertThat(stale.statusCode()).isEqualTo(403);
            assertThat(logout.statusCode()).isEqualTo(204);
            assertThat(loggedOut.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void rejectsAnExpiredSessionOnAnotherInstance() throws Exception {
        // Given
        try (var second = start(); var client = HttpClient.newHttpClient()) {
            HttpResponse<String> initial;
            try (var first = start()) {
                initial = send(client, first, "/", null, null);
            }
            String cookie = cookie(initial);
            String id = cookie.substring(cookie.indexOf('=') + 1).split("[.]", 2)[0];
            try (var connection = database.getConnection();
                 var expire = connection.prepareStatement("""
                         UPDATE JettySessions
                         SET accessTime = accessTime - 3600000, lastAccessTime = lastAccessTime - 3600000,
                             expiryTime = expiryTime - 3600000
                         WHERE sessionId = ?
                         """)) {
                expire.setString(1, id);
                assertThat(expire.executeUpdate()).isOne();
            }

            // When
            var expired = send(client, second, "/submit", cookie, token(initial));

            // Then
            assertThat(expired.statusCode()).isEqualTo(403);
        }
    }

    private Application start() throws Exception {
        var router = new Router();
        var inertia = new Inertia("current", "Sessions", "");
        router.group("/", inertia.middleware(), routes -> {
            routes.get("/", inertia.render("Index", Map.of()));
            routes.post("/submit", request -> inertia.invalid(request, "/", Map.of("title", "Enter a title.")));
            routes.post("/renew", request -> {
                request.renewSessionId();
                return Response.empty(204);
            });
            routes.post("/logout", request -> {
                request.session().invalidate();
                return Response.empty(204);
            });
        });
        return Application.start("127.0.0.1", 0, router, SessionStore.postgres(database));
    }

    private static HttpResponse<String> send(HttpClient client, Application app, String path, String cookie,
                                             String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + path))
                .header("X-Inertia", "true").header("X-Inertia-Version", "current");
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (token != null) {
            request.header("X-CSRF-Token", token);
        }
        if (!path.equals("/")) {
            request.POST(HttpRequest.BodyPublishers.noBody());
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String cookie(HttpResponse<String> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static String token(HttpResponse<String> response) throws Exception {
        var page = Json.read(response.body().getBytes(UTF_8), JsonNode.class);
        return page.required("props").required("csrfToken").asText();
    }
}
