package io.github.acwilan.laravel4j.inertia;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

final class InertiaTest {
    private static final String SCRIPT_IN_TITLE = "</script><script>unsafe()</script>";
    private static final Pattern PAGE_DATA = Pattern.compile("<script type=\"application/json\" data-page=\"app\">(.*?)</script>");

    @Test
    void embedsTheInitialPageInAnHtmlShell() throws Exception {
        // Given
        try (Application app = start(); HttpClient client = client()) {
            // When
            var html = send(client, request(app, "/tasks?sort=title").build());

            // Then
            assertThat(html.statusCode()).isEqualTo(200);
            assertThat(html.headers().firstValue("Vary")).contains("X-Inertia");
            assertThat(html.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(html.headers().firstValue("X-Inertia")).isEmpty();
            assertThat(html.body()).doesNotContain(SCRIPT_IN_TITLE);
            assertThat(html.headers().allValues("Set-Cookie"))
                    .anySatisfy(cookie -> assertThat(cookie).containsIgnoringCase("HttpOnly"));

            var page = embeddedPage(html.body());
            assertThat(page.path("component").asText()).isEqualTo("Tasks/Index");
            assertThat(page.path("url").asText()).isEqualTo("/tasks?sort=title");
            assertThat(page.at("/props/title").asText()).isEqualTo(SCRIPT_IN_TITLE);
            assertThat(page.at("/props/csrfToken").asText()).isNotEmpty();
            assertThat(page.at("/props/errors").isEmpty()).isTrue();
        }
    }

    @Test
    void returnsTheSamePageAsJsonForAnInertiaVisit() throws Exception {
        // Given
        try (Application app = start(); HttpClient client = client()) {
            String path = "/tasks?sort=title";
            var initial = embeddedPage(send(client, request(app, path).build()).body());

            // When
            var visit = send(client, inertiaRequest(app, path, "current").build());

            // Then
            assertThat(visit.statusCode()).isEqualTo(200);
            assertThat(visit.headers().firstValue("X-Inertia")).contains("true");
            assertThat(parse(visit.body())).isEqualTo(initial);
        }
    }

    @Test
    void rejectsMutationsWithoutACsrfToken() throws Exception {
        // Given
        try (Application app = start(); HttpClient client = client()) {
            var request = inertiaRequest(app, "/tasks", "current")
                    .POST(HttpRequest.BodyPublishers.noBody()).build();

            // When
            var denied = send(client, request);

            // Then
            assertThat(denied.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void redirectsAnInvalidMutationEvenWhenItsAssetVersionIsStale() throws Exception {
        // Given
        try (Application app = start(); HttpClient client = client()) {
            var invalid = invalidMutation(app, client);

            // When
            var response = send(client, invalid);

            // Then
            assertThat(response.statusCode()).isEqualTo(303);
            assertThat(response.headers().firstValue("Location")).contains("/tasks");
        }
    }

    @Test
    void keepsValidationErrorsThroughAnAssetRefresh() throws Exception {
        // Given
        try (Application app = start(); HttpClient client = client()) {
            send(client, invalidMutation(app, client));

            // When the client attempts a stale visit and reloads with current assets
            var stale = send(client, inertiaRequest(app, "/tasks", "old").build());
            send(client, inertiaRequest(app, "/tasks/other", "current").build());
            var refreshed = send(client, inertiaRequest(app, "/tasks", "current").build());
            var subsequent = send(client, inertiaRequest(app, "/tasks", "current").build());

            // Then
            assertThat(stale.statusCode()).isEqualTo(409);
            assertThat(stale.headers().firstValue("X-Inertia-Location")).contains("/tasks");
            assertThat(stale.headers().firstValue("X-Inertia-Version")).contains("current");
            assertThat(stale.headers().firstValue("X-Inertia")).isEmpty();
            assertThat(parse(refreshed.body()).at("/props/errors/create/title").asText()).isEqualTo("Enter a title.");
            assertThat(parse(subsequent.body()).at("/props/errors").isEmpty()).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource({"false, 303, Location", "true, 409, X-Inertia-Redirect"})
    void redirectsToAFragment(boolean inertia, int status, String header) throws Exception {
        // Given
        try (Application app = start(); HttpClient client = client()) {
            var visit = inertia ? inertiaRequest(app, "/redirect", "current") : request(app, "/redirect");

            // When
            var response = send(client, visit.build());

            // Then
            assertThat(response.statusCode()).isEqualTo(status);
            assertThat(response.headers().firstValue(header)).contains("/tasks#list");
        }
    }

    private static HttpRequest invalidMutation(Application app, HttpClient client) throws Exception {
        var page = send(client, inertiaRequest(app, "/tasks", "current").build());
        String token = parse(page.body()).at("/props/csrfToken").asText();
        return inertiaRequest(app, "/tasks", "old")
                .header("X-CSRF-Token", token)
                .header("X-Inertia-Error-Bag", "create")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    @Test
    void filtersPartialPropsBeforeEvaluatingSuppliers() throws Exception {
        // Given
        var calls = new AtomicInteger();
        var inertia = new Inertia("current", "Tasks", "");
        var router = new Router();
        router.get("/tasks", inertia.render("Tasks/Index", Map.of(
                "summary", Inertia.defer(calls::incrementAndGet),
                "expensive", Inertia.lazy(calls::incrementAndGet),
                "profile", Map.of("name", "Ada", "email", "ada@example.test", "role", "admin"))));

        try (Application app = Application.start("127.0.0.1", 0, router); HttpClient client = client()) {
            // When
            var response = send(client, inertiaRequest(app, "/tasks", "current")
                    .header("X-Inertia-Partial-Component", "Tasks/Index")
                    .header("X-Inertia-Partial-Data", "summary, expensive, profile.name, profile.email")
                    .header("X-Inertia-Partial-Except", "expensive, profile.email, errors, csrfToken")
                    .build());

            // Then
            var page = parse(response.body());
            assertThat(page.at("/props/summary").asInt()).isEqualTo(1);
            assertThat(page.at("/props/profile")).isEqualTo(parse("{\"name\":\"Ada\"}"));
            assertThat(page.at("/props/expensive").isMissingNode()).isTrue();
            assertThat(page.at("/props/errors").isObject()).isTrue();
            assertThat(page.at("/props/csrfToken").asText()).isNotBlank();
            assertThat(page.path("deferredProps").isMissingNode()).isTrue();
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void announcesDeferredGroupsOnFullVisitsEvenWithPartialHeaders(boolean inertiaVisit) throws Exception {
        // Given
        var calls = new AtomicInteger();
        var inertia = new Inertia("current", "Tasks", "");
        var router = new Router();
        router.get("/tasks", inertia.render("Tasks/Index", Map.of(
                "summary", Inertia.defer(() -> calls.incrementAndGet()),
                "related", Inertia.defer("sidebar", () -> calls.incrementAndGet()),
                "title", Inertia.lazy(() -> "Tasks"))));

        try (Application app = Application.start("127.0.0.1", 0, router); HttpClient client = client()) {
            var visit = inertiaVisit ? inertiaRequest(app, "/tasks", "current") : request(app, "/tasks");

            // When
            var response = send(client, visit
                    .header("X-Inertia-Partial-Component", inertiaVisit ? "Tasks/Other" : "Tasks/Index")
                    .header("X-Inertia-Partial-Data", "summary").build());

            // Then
            var page = inertiaVisit ? parse(response.body()) : embeddedPage(response.body());
            assertThat(page.at("/props/title").asText()).isEqualTo("Tasks");
            assertThat(page.at("/props/summary").isMissingNode()).isTrue();
            assertThat(page.at("/props/related").isMissingNode()).isTrue();
            assertThat(page.path("deferredProps")).isEqualTo(parse("""
                    {"default":["summary"],"sidebar":["related"]}
                    """));
            assertThat(calls.get()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 400, 503})
    void usesRenderedHtmlOrFallsBackToTheClientShell(int status) throws Exception {
        // Given
        var ssrCalls = new AtomicInteger();
        var renderer = new Router();
        renderer.post("/render", request -> {
            ssrCalls.incrementAndGet();
            var page = request.json(JsonNode.class);
            assertThat(page.path("component").asText()).isEqualTo("Tasks/Index");
            if (status == 400) {
                return Response.json(200, Map.of("error", "Invalid renderer payload"));
            }
            return Response.json(status, Map.of(
                    "head", List.of("<title>Rendered tasks</title>"),
                    "body", "<div id=\"app\" data-server-rendered><h1>Rendered tasks</h1></div>"));
        });
        try (Application ssr = Application.start("127.0.0.1", 0, renderer); HttpClient client = client()) {
            var gateway = new SsrGateway(URI.create("http://127.0.0.1:" + ssr.port() + "/render"));
            var inertia = new Inertia("current", "Tasks", "", gateway);
            var routes = new Router();
            routes.get("/tasks", inertia.render("Tasks/Index", Map.of("title", SCRIPT_IN_TITLE)));
            try (Application app = Application.start("127.0.0.1", 0, routes)) {
                // When
                var html = send(client, request(app, "/tasks").build());

                // Then
                assertThat(html.statusCode()).isEqualTo(200);
                if (status == 200) {
                    assertThat(html.body()).contains("<title>Rendered tasks</title>", "<h1>Rendered tasks</h1>");
                } else {
                    assertThat(html.body()).contains("<div id=\"app\"></div>").doesNotContain(SCRIPT_IN_TITLE);
                    assertThat(embeddedPage(html.body()).at("/props/title").asText()).isEqualTo(SCRIPT_IN_TITLE);
                }

                var visit = send(client, inertiaRequest(app, "/tasks", "current").build());
                assertThat(parse(visit.body()).path("component").asText()).isEqualTo("Tasks/Index");
                assertThat(ssrCalls.get()).isEqualTo(1);
            }
        }
    }

    private static Application start() throws Exception {
        var inertia = new Inertia("current", "Tasks", "<script type=\"module\" src=\"/assets/app.js\"></script>");
        var router = new Router();
        router.group("/tasks", inertia.middleware(), routes -> {
            routes.get("/", inertia.render("Tasks/Index", Map.of("title", SCRIPT_IN_TITLE)));
            routes.get("/other", inertia.render("Tasks/Other", Map.of()));
            routes.post("/", request -> inertia.invalid(request, "/tasks", Map.of("title", "Enter a title.")));
        });
        router.get("/redirect", request -> inertia.redirect(request, "/tasks#list"));
        return Application.start("127.0.0.1", 0, router);
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private static HttpRequest.Builder request(Application app, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + path));
    }

    private static HttpRequest.Builder inertiaRequest(Application app, String path, String version) {
        return request(app, path).header("X-Inertia", "true").header("X-Inertia-Version", version);
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode embeddedPage(String html) throws Exception {
        var match = PAGE_DATA.matcher(html);
        assertThat(match.find()).as("page JSON embedded in the HTML").isTrue();
        return parse(match.group(1));
    }

    private static JsonNode parse(String body) throws Exception {
        return Json.read(body.getBytes(StandardCharsets.UTF_8), JsonNode.class);
    }
}
