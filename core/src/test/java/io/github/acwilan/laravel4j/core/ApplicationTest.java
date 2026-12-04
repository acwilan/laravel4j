package io.github.acwilan.laravel4j.core;

import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ApplicationTest {
    @Test
    void matchesStaticRoutesAndParametersAndReportsAllowedMethods() throws Exception {
        var routes = new Router();
        routes.get("/tasks/{id}", request -> Response.text(200, request.pathParam("id")));
        routes.get("/tasks/new", request -> Response.text(200, "new task"));
        routes.delete("/tasks/{task}", request -> Response.text(200, request.pathParam("task")));
        routes.get("/virtual", request -> Response.json(200, Thread.currentThread().isVirtual()));
        assertThrows(IllegalArgumentException.class, () -> routes.get("/tasks/{task}", request -> Response.empty(200)));

        try (Application app = Application.start("127.0.0.1", 0, routes);
             HttpClient client = HttpClient.newHttpClient()) {
            assertEquals("new task", send(client, app, "GET", "/tasks/new").body());
            assertEquals("hello world", send(client, app, "GET", "/tasks/hello%20world").body());
            assertEquals("test", send(client, app, "DELETE", "/tasks/test").body());
            var head = send(client, app, "HEAD", "/tasks/test");
            assertEquals(200, head.statusCode());
            assertEquals("", head.body());
            assertEquals(404, send(client, app, "GET", "/missing").statusCode());

            var denied = send(client, app, "POST", "/tasks/test");
            assertEquals(405, denied.statusCode());
            assertEquals("DELETE, GET, HEAD", denied.headers().firstValue("Allow").orElseThrow());
            assertEquals("true", send(client, app, "GET", "/virtual").body());
        }
    }

    @Test
    void runsNestedMiddlewareInRegistrationOrderAndAllowsShortCircuiting() throws Exception {
        var routes = new Router();
        routes.group("/api", (request, next) -> next.handle(request).withHeader("X-Outer", "1"),
                outer -> outer.group("/tasks", (request, next) -> {
                    if (request.header("X-Blocked").isPresent()) {
                        return Response.empty(403);
                    }
                    var response = next.handle(request);
                    assertEquals("handler", response.headers().get("X-Step"));
                    return response.withHeader("X-Step", "inner");
                }, inner -> inner.get("/{id}", request -> Response.text(200, request.pathParam("id"))
                        .withHeader("X-Step", "handler"))));

        try (Application app = Application.start("127.0.0.1", 0, routes);
             HttpClient client = HttpClient.newHttpClient()) {
            var response = send(client, app, "GET", "/api/tasks/42");
            assertEquals("42", response.body());
            assertEquals("inner", response.headers().firstValue("X-Step").orElseThrow());
            assertEquals("1", response.headers().firstValue("X-Outer").orElseThrow());
            var blocked = client.send(HttpRequest.newBuilder(uri(app, "/api/tasks/42"))
                    .header("X-Blocked", "true").build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(403, blocked.statusCode());
            assertEquals("1", blocked.headers().firstValue("X-Outer").orElseThrow());
        }
    }

    @Test
    void decodesTypedJsonAndHandlesInvalidRequests() throws Exception {
        var routes = new Router();
        routes.post("/", request -> Response.json(200, request.json(Input.class)));
        routes.get("/broken", request -> {
            throw new IllegalStateException("private value");
        });

        try (Application app = Application.start("127.0.0.1", 0, routes);
             HttpClient client = HttpClient.newHttpClient();
             var validation = new Validation()) {
            var valid = postJson(client, app, """
                    {"title":"Write tests"}
                    """);
            assertEquals(200, valid.statusCode());
            assertEquals("{\"title\":\"Write tests\"}", valid.body());
            assertTrue(validation.errors(new Input(null)).containsKey("title"));
            assertEquals(Map.of(), validation.errors(new Input("Write tests")));

            assertEquals(400, postJson(client, app, "{").statusCode());
            assertEquals(400, postJson(client, app, "{} {}").statusCode());
            assertEquals(400, postJson(client, app, "null").statusCode());
            assertEquals(400, postJson(client, app, "{\"title\":true}").statusCode());
            var oversized = postJson(client, app, " ".repeat(1024 * 1024 + 1));
            assertEquals(413, oversized.statusCode());
            assertEquals("close", oversized.headers().firstValue("Connection").orElse(""));
            assertEquals(415, send(client, app, "POST", "/").statusCode());

            var broken = send(client, app, "GET", "/broken");
            assertEquals(500, broken.statusCode());
            assertEquals("Internal Server Error", broken.body());
        }
    }

    private static HttpResponse<String> send(HttpClient client, Application app, String method, String path)
            throws Exception {
        var request = HttpRequest.newBuilder(uri(app, path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> postJson(HttpClient client, Application app, String json) throws Exception {
        var request = HttpRequest.newBuilder(uri(app, "/"))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static URI uri(Application app, String path) {
        return URI.create("http://127.0.0.1:" + app.port() + path);
    }

    private record Input(@NotBlank String title) {
    }
}
