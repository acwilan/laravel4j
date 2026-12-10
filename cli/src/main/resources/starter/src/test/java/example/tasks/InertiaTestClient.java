package example.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Json;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

final class InertiaTestClient implements AutoCloseable {
    private static final Pattern INITIAL_PAGE = Pattern.compile("data-page=\"app\">(.*?)</script>", Pattern.DOTALL);

    private final URI origin;
    private final HttpClient client = HttpClient.newBuilder()
            .cookieHandler(new CookieManager())
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private String version;
    private String token;

    InertiaTestClient(URI origin) {
        this.origin = origin;
    }

    @Override
    public void close() {
        client.close();
    }

    void open(String path) throws IOException, InterruptedException {
        var response = send(request(path).GET().build());
        assertThat(response.statusCode()).withFailMessage(response::body).isEqualTo(200);
        var match = INITIAL_PAGE.matcher(response.body());
        assertThat(match.find()).as("Inertia page in %s", path).isTrue();
        updatePageState(page(match.group(1)));
        assertThat(token).as("CSRF token in %s", path).isNotEmpty();
    }

    HttpResponse<String> visit(String path) throws IOException, InterruptedException {
        return send(inertia(path).GET().build());
    }

    HttpResponse<String> submit(String method, String path, Map<String, ?> data)
            throws IOException, InterruptedException {
        return submit(method, path, data, true);
    }

    HttpResponse<String> submit(String method, String path, Map<String, ?> data, boolean csrf)
            throws IOException, InterruptedException {
        var request = inertia(path).method(method, HttpRequest.BodyPublishers.ofString(Json.write(data)))
                .header("Content-Type", "application/json");
        if (csrf) {
            request.header("X-CSRF-Token", token);
        }
        return send(request.build());
    }

    static void assertRedirect(HttpResponse<String> response, int status, String location) {
        assertThat(response.statusCode()).withFailMessage(response::body).isEqualTo(status);
        assertThat(response.headers().firstValue("Location")).contains(location);
    }

    HttpResponse<String> validate(String method, String path, Map<String, ?> data, boolean csrf)
            throws IOException, InterruptedException {
        var request = request(path).method(method, HttpRequest.BodyPublishers.ofString(Json.write(data)))
                .header("Content-Type", "application/json")
                .header("X-Validate-Only", "true");
        if (csrf) {
            request.header("X-CSRF-Token", token);
        }
        return send(request.build());
    }

    static void assertValidationError(HttpResponse<String> response, String field, String message) throws IOException {
        assertThat(response.statusCode()).withFailMessage(response::body).isEqualTo(200);
        assertThat(page(response.body()).path("props").path("errors").path(field).textValue())
                .as("validation error for %s", field).isEqualTo(message);
    }

    static JsonNode page(String body) throws IOException {
        return Json.read(body.getBytes(StandardCharsets.UTF_8), JsonNode.class);
    }

    private HttpRequest.Builder request(String path) {
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("Expected an origin-relative path: " + path);
        }
        return HttpRequest.newBuilder(URI.create(origin + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpRequest.Builder inertia(String path) {
        if (version == null) {
            throw new IllegalStateException("Open an Inertia page before sending Inertia requests");
        }
        return request(path).header("X-Inertia", "true").header("X-Inertia-Version", version);
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200 && response.headers().firstValue("X-Inertia")
                .filter("true"::equalsIgnoreCase).isPresent()) {
            updatePageState(page(response.body()));
        }
        return response;
    }

    private void updatePageState(JsonNode page) {
        version = page.path("version").asText();
        token = page.at("/props/csrfToken").asText();
    }
}
