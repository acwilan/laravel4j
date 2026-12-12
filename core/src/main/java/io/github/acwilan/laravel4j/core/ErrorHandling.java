package io.github.acwilan.laravel4j.core;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Configures reporting and the public response for unexpected request failures. */
public record ErrorHandling(Consumer<Failure> reporter, Supplier<Response> renderer) {
    private static final System.Logger LOG = System.getLogger(Application.class.getName());

    /** Configures error reporting and client-facing error responses. */
    public ErrorHandling {
        Objects.requireNonNull(reporter);
        Objects.requireNonNull(renderer);
    }

    /** Returns the default error-handling configuration. */
    public static ErrorHandling defaults() {
        return new ErrorHandling(ErrorHandling::logFailure, ErrorHandling::genericResponse);
    }

    Response handleUnexpected(String method, Exception exception) {
        var failure = new Failure(method, exception);
        try {
            reporter.accept(failure);
        } catch (RuntimeException reportingFailure) {
            logFailure(failure);
            logEvent("http.error.reporter_failed", new Failure(method, reportingFailure));
        }

        try {
            var response = Objects.requireNonNull(renderer.get(), "Error renderer returned null");
            if (response.status() >= 500 && response.status() <= 599) {
                return response;
            }
            throw new IllegalArgumentException("Error renderer must return a 5xx response");
        } catch (RuntimeException renderingFailure) {
            logEvent("http.error.renderer_failed", new Failure(method, renderingFailure));
            return genericResponse();
        }
    }

    private static Response genericResponse() {
        return Response.text(500, "Internal Server Error");
    }

    private static void logFailure(Failure failure) {
        logEvent("http.request.failed", failure);
    }

    private static void logEvent(String event, Failure failure) {
        var location = failure.exception().getStackTrace();
        LOG.log(System.Logger.Level.ERROR, Json.write(Map.of(
                "event", event,
                "method", failure.method(),
                "exception", failure.exception().getClass().getName(),
                "location", location.length == 0 ? "" : location[0].toString())));
    }

    /** Information about a request failure passed to the reporter. */
    public record Failure(String method, Exception exception) {
    }
}
