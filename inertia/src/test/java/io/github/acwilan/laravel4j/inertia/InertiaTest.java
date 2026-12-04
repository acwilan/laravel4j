package io.github.acwilan.laravel4j.inertia;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Router;
import org.junit.jupiter.api.Test;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class InertiaTest {
    private static final String SCRIPT_IN_TITLE = "</script><script>unsafe()</script>";
    private static final Pattern PAGE_DATA = Pattern.compile("<script type=\"application/json\" data-page=\"app\">(.*?)</script>");

    @Test
    void respondsWithTheV3HtmlShellOrInertiaJson() throws Exception {
        try (Application app = start();
             HttpClient client = client()) {
            var html = send(client, request(app, "/tasks?sort=title").build());
            assertEquals(200, html.statusCode());
            assertEquals("X-Inertia", html.headers().firstValue("Vary").orElseThrow());
            assertEquals("no-store", html.headers().firstValue("Cache-Control").orElseThrow());
            assertFalse(html.headers().firstValue("X-Inertia").isPresent());
            assertFalse(html.body().contains(SCRIPT_IN_TITLE));

            var pageData = PAGE_DATA.matcher(html.body());
            assertTrue(pageData.find());
            var initial = parse(pageData.group(1));
            assertEquals("Tasks/Index", initial.path("component").asText());
            assertEquals("/tasks?sort=title", initial.path("url").asText());
            assertEquals(SCRIPT_IN_TITLE, initial.path("props").path("title").asText());
            assertFalse(initial.path("props").path("csrfToken").asText().isEmpty());
            assertTrue(initial.path("props").path("errors").isEmpty());

            var visit = send(client, inertiaRequest(app, "/tasks?sort=title", "current").build());
            assertEquals(200, visit.statusCode());
            assertEquals("true", visit.headers().firstValue("X-Inertia").orElseThrow());
            assertEquals(initial, parse(visit.body()));
        }
    }

    @Test
    void protectsMutationsAndKeepsValidationErrorsThroughAnAssetRefresh() throws Exception {
        try (Application app = start();
             HttpClient client = client()) {
            var denied = send(client, inertiaRequest(app, "/tasks", "current")
                    .POST(HttpRequest.BodyPublishers.noBody()).build());
            assertEquals(403, denied.statusCode());

            var page = send(client, inertiaRequest(app, "/tasks", "current").build());
            String token = parse(page.body()).path("props").path("csrfToken").asText();
            assertFalse(token.isEmpty());
            assertTrue(page.headers().allValues("Set-Cookie").stream()
                    .anyMatch(cookie -> cookie.toLowerCase(java.util.Locale.ROOT).contains("httponly")));

            var failed = send(client, inertiaRequest(app, "/tasks", "old")
                    .header("X-CSRF-Token", token)
                    .header("X-Inertia-Error-Bag", "create")
                    .POST(HttpRequest.BodyPublishers.noBody()).build());
            assertEquals(303, failed.statusCode());
            assertEquals("/tasks", failed.headers().firstValue("Location").orElseThrow());

            var stale = send(client, inertiaRequest(app, "/tasks", "old").build());
            assertEquals(409, stale.statusCode());
            assertEquals("/tasks", stale.headers().firstValue("X-Inertia-Location").orElseThrow());
            assertEquals("current", stale.headers().firstValue("X-Inertia-Version").orElseThrow());
            assertFalse(stale.headers().firstValue("X-Inertia").isPresent());

            send(client, inertiaRequest(app, "/tasks/other", "current").build());
            var props = parse(send(client, inertiaRequest(app, "/tasks", "current").build()).body()).path("props");
            assertEquals("Enter a title.", props.at("/errors/create/title").asText());
            var next = parse(send(client, inertiaRequest(app, "/tasks", "current").build()).body());
            assertTrue(next.at("/props/errors").isEmpty());
        }
    }

    @Test
    void sendsFragmentRedirectsAsInertiaVisits() throws Exception {
        try (Application app = start();
             HttpClient client = client()) {
            var normal = send(client, request(app, "/redirect").build());
            assertEquals(303, normal.statusCode());
            assertEquals("/tasks#list", normal.headers().firstValue("Location").orElseThrow());
            var inertia = send(client, inertiaRequest(app, "/redirect", "current").build());
            assertEquals(409, inertia.statusCode());
            assertEquals("/tasks#list", inertia.headers().firstValue("X-Inertia-Redirect").orElseThrow());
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

    private static JsonNode parse(String body) throws Exception {
        return Json.read(body.getBytes(StandardCharsets.UTF_8), JsonNode.class);
    }
}
