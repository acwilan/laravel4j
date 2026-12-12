package io.github.acwilan.laravel4j.core;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Configures how unexpected request exceptions are reported and rendered.
 * The application converts {@link HttpException} and validation failures
 * directly to responses. For unexpected exceptions it calls the reporter
 * before the renderer. Reporter runtime failures are logged and rendering
 * continues. A renderer runtime failure, null result, or non-5xx status
 * falls back to a generic 500 response.
 *
 * @param reporter the callback receiving the original failure
 * @param renderer the supplier of a non-null, client-safe 5xx response
 */
public record ErrorHandling(Consumer<Failure> reporter, Supplier<Response> renderer) {
    private static final System.Logger LOG = System.getLogger(Application.class.getName());

    /**
     * Creates a request error policy.
     *
     * @param reporter the callback receiving the original failure
     * @param renderer the supplier of a non-null, client-safe 5xx response
     * @throws NullPointerException if either callback is null
     */
    public ErrorHandling {
        Objects.requireNonNull(reporter);
        Objects.requireNonNull(renderer);
    }

    /**
     * Reports exception type and location through the application logger and
     * renders a plain-text 500 response with {@code Internal Server Error}.
     *
     * @return the default policy
     */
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

    /**
     * Describes an unexpected request exception passed to the reporter.
     *
     * @param method the incoming HTTP method
     * @param exception the original exception
     */
    public record Failure(String method, Exception exception) {
    }
}
