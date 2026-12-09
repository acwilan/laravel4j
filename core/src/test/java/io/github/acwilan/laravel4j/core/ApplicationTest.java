package io.github.acwilan.laravel4j.core;

import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class ApplicationTest {
    @Test
    void registersAllProvidersBeforeBootingAndServesTheirRoutes() throws Exception {
        // Given
        List<String> calls = new ArrayList<>();
        var first = new ServiceProvider() {
            @Override
            public void register() {
                calls.add("register first");
            }

            @Override
            public void boot(Router router) {
                calls.add("boot first");
                router.get("/provided", request -> Response.text(200, "provided"));
            }

            @Override
            public void close() {
                calls.add("close first");
            }
        };
        var second = new ServiceProvider() {
            @Override
            public void register() {
                calls.add("register second");
            }

            @Override
            public void boot(Router router) {
                calls.add("boot second");
            }

            @Override
            public void close() {
                calls.add("close second");
            }
        };

        // When the app starts, serves a provider route, and shuts down
        HttpResponse<String> response;
        try (var app = Application.start("127.0.0.1", 0, List.of(first, second));
             var client = HttpClient.newHttpClient()) {
            response = send(client, app, "GET", "/provided");
        }

        // Then
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("provided");
        assertThat(calls).containsExactly("register first", "register second", "boot first", "boot second",
                "close second", "close first");
    }

    @Test
    void closesProvidersWhenRegistrationFails() {
        // Given
        List<String> calls = new ArrayList<>();
        var startupFailure = new IllegalStateException("registration failed");
        var first = new ServiceProvider() {
            @Override
            public void register() {
                calls.add("register first");
            }

            @Override
            public void boot(Router router) {
                calls.add("boot first");
            }

            @Override
            public void close() {
                calls.add("close first");
            }
        };
        var second = new ServiceProvider() {
            @Override
            public void register() {
                throw startupFailure;
            }

            @Override
            public void close() {
                calls.add("close second");
            }
        };

        // When
        var failure = catchThrowable(() -> Application.start("127.0.0.1", 0, List.of(first, second)));

        // Then
        assertThat(failure).isSameAs(startupFailure);
        assertThat(calls).containsExactly("register first", "close second", "close first");
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /tasks/new, 200, new task",
            "GET, /tasks/hello%20world, 200, hello world",
            "DELETE, /tasks/test, 200, test",
            "HEAD, /tasks/test, 200, ''",
            "GET, /missing, 404, Not Found",
            "GET, /virtual, 200, true"
    })
    void dispatchesRequests(String method, String path, int status, String body) throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, method, path);

            // Then
            assertThat(response.statusCode()).isEqualTo(status);
            assertThat(response.body()).isEqualTo(body);
        }
    }

    @Test
    void reportsAllowedMethods() throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "POST", "/tasks/test");

            // Then
            assertThat(response.statusCode()).isEqualTo(405);
            assertThat(response.headers().firstValue("Allow")).contains("DELETE, GET, HEAD");
        }
    }

    @Test
    void rejectsDuplicateRoutePatterns() {
        // Given
        var router = routes();

        // When
        var failure = catchThrowable(() -> router.get("/tasks/{task}", request -> Response.empty(200)));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void runsNestedMiddlewareInRegistrationOrder() throws Exception {
        // Given
        List<String> calls = new CopyOnWriteArrayList<>();
        try (Application app = Application.start("127.0.0.1", 0, nestedRoutes(calls));
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", "/api/tasks/42");

            // Then
            assertThat(response.body()).isEqualTo("42");
            assertThat(calls).containsExactly("outer entered", "inner entered", "handler", "inner returned",
                    "outer returned");
        }
    }

    @Test
    void allowsMiddlewareToShortCircuit() throws Exception {
        // Given
        List<String> calls = new CopyOnWriteArrayList<>();
        try (Application app = Application.start("127.0.0.1", 0, nestedRoutes(calls));
             HttpClient client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(uri(app, "/api/tasks/42")).header("X-Blocked", "true").build();

            // When
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());

            // Then
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(calls).containsExactly("outer entered", "inner entered", "outer returned");
        }
    }

    @Test
    void dispatchesAnEncodedNamedUrlUnderNestedPrefixes() throws Exception {
        // Given
        var router = new Router();
        Middleware passThrough = (request, next) -> next.handle(request);
        router.group("/teams/{team}", passThrough, outer ->
                outer.group("/tasks", passThrough, inner ->
                        inner.get("/{id}", "team.tasks.show", request ->
                                Response.text(200, request.pathParam("team") + ":" + request.pathParam("id")))));
        String path = router.url("team.tasks.show", Map.of("team", "café +?", "id", 12));
        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", path);

            // Then
            assertThat(path).isEqualTo("/teams/caf%C3%A9%20%2B%3F/tasks/12");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("café +?:12");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "GET, index, '', 200, index",
            "GET, create, /create, 200, create",
            "POST, store, '', 200, store",
            "GET, show, /42, 200, show:42",
            "GET, edit, /42/edit, 200, edit:42",
            "PUT, update, /42, 200, update:42",
            "PATCH, update, /42, 200, update:42",
            "DELETE, destroy, /42, 200, destroy:42"
    })
    void dispatchesResourceActions(String method, String action, String suffix, int status, String body)
            throws Exception {
        // Given
        var router = new Router();
        router.group("/api", (request, next) -> next.handle(request).withHeader("X-Outer", "yes"), outer ->
                outer.group("/v1", (request, next) -> next.handle(request).withHeader("X-Inner", "yes"), inner ->
                        inner.resource("/tasks", "tasks", "task", new TaskResource())));
        Map<String, ?> params = suffix.startsWith("/42") ? Map.of("task", "42") : Map.of();
        String path = router.url("tasks." + action, params);
        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, method, path);

            // Then
            assertThat(path).isEqualTo("/api/v1/tasks" + suffix);
            assertThat(response.statusCode()).isEqualTo(status);
            assertThat(response.body()).isEqualTo(body);
            assertThat(response.headers().firstValue("X-Outer")).contains("yes");
            assertThat(response.headers().firstValue("X-Inner")).contains("yes");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad-id", "9223372036854775808"})
    void rejectsMalformedTypedPathParameters(String value) throws Exception {
        // Given
        var router = new Router();
        router.resource("/tasks", "tasks", "task", new TaskResource());
        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", "/tasks/" + value);

            // Then
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body()).isEqualTo("Invalid path parameter: task");
        }
    }

    @Test
    void rejectsDatesThatTheTypedParserCannotRead() throws Exception {
        // Given
        var router = new Router();
        router.get("/schedule/{date}", request ->
                Response.json(200, request.pathParam("date", LocalDate::parse).getDayOfMonth()));
        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", "/schedule/not-a-date");

            // Then
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body()).isEqualTo("Invalid path parameter: date");
        }
    }

    @Test
    void rejectsAConflictingResourceRegistrationWithoutRegisteringAnyActions() {
        // Given
        var router = new Router();
        router.delete("/tasks/{id}", request -> Response.empty(204));

        // When
        var failure = catchThrowable(() -> router.resource("/tasks", "tasks", "task", new TaskResource()));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Duplicate route: DELETE /tasks/{task}");
        assertThat(catchThrowable(() -> router.url("tasks.index"))).hasMessage("Unknown route name: tasks.index");
        router.get("/tasks", "tasks.index", request -> Response.empty(200));
        assertThat(router.url("tasks.index")).isEqualTo("/tasks");
    }

    @Test
    void decodesTypedJson() throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = postJson(client, app, "{\"title\":\"Write tests\"}");

            // Then
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"title\":\"Write tests\"}");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{} {}", "null", "{\"title\":true}"})
    void rejectsInvalidJson(String json) throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = postJson(client, app, json);

            // Then
            assertThat(response.statusCode()).isEqualTo(400);
        }
    }

    @Test
    void closesTheConnectionAfterRejectingAnOversizedBody() throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            String oversized = " ".repeat(1024 * 1024 + 1);

            // When the client posts the oversized body and sends a follow-up request
            var rejected = postJson(client, app, oversized);
            var followUp = postJson(client, app, "{\"title\":\"Still connected\"}");

            // Then
            assertThat(rejected.statusCode()).isEqualTo(413);
            assertThat(rejected.headers().firstValue("Connection")).contains("close");
            assertThat(followUp.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void rejectsUnsupportedContentTypes() throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "POST", "/");

            // Then
            assertThat(response.statusCode()).isEqualTo(415);
        }
    }

    @Test
    void returnsAGenericResponseForUnexpectedErrors() throws Exception {
        // Given
        try (Application app = Application.start("127.0.0.1", 0, routes());
             HttpClient client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", "/broken");

            // Then
            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).isEqualTo("Internal Server Error");
        }
    }

    @Test
    void reportsUnexpectedErrorsAndUsesTheExplicitPublicResponse() throws Exception {
        // Given
        var reported = new CopyOnWriteArrayList<ErrorHandling.Failure>();
        var errors = new ErrorHandling(reported::add, () -> Response.json(500, Map.of("message", "Try again")));
        try (var app = Application.start("127.0.0.1", 0, routes(), SessionStore.inMemory(), errors);
             var client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", "/broken");

            // Then
            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).isEqualTo("{\"message\":\"Try again\"}");
            assertThat(reported).singleElement().satisfies(failure -> {
                assertThat(failure.method()).isEqualTo("GET");
                assertThat(failure.exception()).isInstanceOf(IllegalStateException.class).hasMessage("private value");
            });
        }
    }

    @Test
    void fallsBackToTheGenericResponseWhenErrorHooksFail() throws Exception {
        // Given
        var errors = new ErrorHandling(failure -> { throw new IllegalStateException("private report"); },
                () -> { throw new IllegalStateException("private rendering"); });
        try (var app = Application.start("127.0.0.1", 0, routes(), SessionStore.inMemory(), errors);
             var client = HttpClient.newHttpClient()) {
            // When
            var response = send(client, app, "GET", "/broken");

            // Then
            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).isEqualTo("Internal Server Error");
        }
    }

    @Test
    void readinessTracksDependencyRecoveryWhileLivenessStaysAvailable() throws Exception {
        // Given
        var ready = new AtomicBoolean(false);
        var router = new Router();
        Health.mount(router, "/health/live", "/health/ready", () -> {
            if (!ready.get()) {
                throw new IllegalStateException("private dependency detail");
            }
            return true;
        });
        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newHttpClient()) {
            // When
            var unavailable = send(client, app, "GET", "/health/ready");
            var liveness = send(client, app, "GET", "/health/live");
            ready.set(true);
            var recovered = send(client, app, "GET", "/health/ready");

            // Then
            assertThat(unavailable.statusCode()).isEqualTo(503);
            assertThat(unavailable.body()).isEqualTo("{\"status\":\"unavailable\"}");
            assertThat(unavailable.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(liveness.statusCode()).isEqualTo(200);
            assertThat(recovered.statusCode()).isEqualTo(200);
            assertThat(recovered.body()).isEqualTo("{\"status\":\"ready\"}");
        }
    }

    @ParameterizedTest
    @CsvSource(value = {"<null>, false", "Write tests, true"}, nullValues = "<null>")
    void validatesTypedInput(String title, boolean valid) {
        // Given
        try (var validation = new Validation()) {
            var input = new Input(title);

            // When
            var errors = validation.errors(input);

            // Then
            assertThat(errors.keySet()).containsExactlyElementsOf(valid ? List.of() : List.of("title"));
        }
    }

    private static Router routes() {
        var router = new Router();
        router.get("/tasks/{id}", request -> Response.text(200, request.pathParam("id")));
        router.get("/tasks/new", request -> Response.text(200, "new task"));
        router.delete("/tasks/{task}", request -> Response.text(200, request.pathParam("task")));
        router.get("/virtual", request -> Response.json(200, Thread.currentThread().isVirtual()));
        router.post("/", request -> Response.json(200, request.json(Input.class)));
        router.get("/broken", request -> {
            throw new IllegalStateException("private value");
        });
        return router;
    }

    private static Router nestedRoutes(List<String> calls) {
        var router = new Router();
        router.group("/api", (request, next) -> {
            calls.add("outer entered");
            var response = next.handle(request);
            calls.add("outer returned");
            return response;
        }, outer -> outer.group("/tasks", (request, next) -> {
            calls.add("inner entered");
            if (request.header("X-Blocked").isPresent()) {
                return Response.empty(403);
            }
            var response = next.handle(request);
            calls.add("inner returned");
            return response;
        }, inner -> inner.get("/{id}", request -> {
            calls.add("handler");
            return Response.text(200, request.pathParam("id"));
        })));
        return router;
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

    private static final class TaskResource implements ResourceController {
        @Override
        public Response index(Request request) {
            return Response.text(200, "index");
        }

        @Override
        public Response create(Request request) {
            return Response.text(200, "create");
        }

        @Override
        public Response store(Request request) {
            return Response.text(200, "store");
        }

        @Override
        public Response show(Request request) {
            return member("show", request);
        }

        @Override
        public Response edit(Request request) {
            return member("edit", request);
        }

        @Override
        public Response update(Request request) {
            return member("update", request);
        }

        @Override
        public Response destroy(Request request) {
            return member("destroy", request);
        }

        private Response member(String action, Request request) {
            long id = request.pathParam("task", Long::parseLong);
            return Response.text(200, action + ":" + id);
        }
    }

    private record Input(@NotBlank String title) {
    }
}
