package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class RouterTest {
    @Test
    void generatesTheRootUrlWithoutParameters() {
        // Given
        var router = new Router();
        router.get("/", "home", request -> Response.empty(200));

        // When
        String url = router.url("home");

        // Then
        assertThat(url).isEqualTo("/");
    }

    @Test
    void encodesReservedCharactersWithinAParameter() {
        // Given
        var router = new Router();
        router.get("/files/{name}", "files.show", request -> Response.empty(200));

        // When
        String url = router.url("files.show", Map.of("name", "a/b#c%?*~+;"));

        // Then
        assertThat(url).isEqualTo("/files/a%2Fb%23c%25%3F%2A~%2B%3B");
    }

    @Test
    void rejectsDuplicateNamesAcrossGroupsAndMethods() {
        // Given
        var router = new Router();
        router.get("/tasks", "tasks.index", request -> Response.empty(200));

        // When
        var failure = catchThrowable(() ->
                router.group("/api", (request, next) -> next.handle(request), group ->
                        group.post("/tasks", "tasks.index", request -> Response.empty(201))));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class).hasMessage("Duplicate route name: tasks.index");
        assertThat(router.url("tasks.index")).isEqualTo("/tasks");
        router.post("/api/tasks", "api.tasks.store", request -> Response.empty(201));
    }

    @Test
    void rejectsUnknownNames() {
        // Given
        var router = new Router();

        // When
        var failure = catchThrowable(() -> router.url("missing"));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class).hasMessage("Unknown route name: missing");
    }

    @Test
    void rejectsMissingParameters() {
        // Given
        var router = new Router();
        router.get("/tasks/{task}", "tasks.show", request -> Response.empty(200));

        // When
        var failure = catchThrowable(() -> router.url("tasks.show"));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class).hasMessage("Missing path parameter: task");
    }

    @Test
    void rejectsExtraParameters() {
        // Given
        var router = new Router();
        router.get("/tasks/{task}", "tasks.show", request -> Response.empty(200));

        // When
        var failure = catchThrowable(() -> router.url("tasks.show", Map.of("task", 42, "page", 2)));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class).hasMessage("Unexpected path parameters for route: tasks.show");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".", ".."})
    void rejectsInvalidParameterSegments(String value) {
        // Given
        var router = new Router();
        router.get("/tasks/{task}", "tasks.show", request -> Response.empty(200));

        // When
        var failure = catchThrowable(() -> router.url("tasks.show", Map.of("task", value)));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid path parameter: task");
    }
}
