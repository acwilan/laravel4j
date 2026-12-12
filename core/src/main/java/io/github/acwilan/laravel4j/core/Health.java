package io.github.acwilan.laravel4j.core;

import java.util.Map;
import java.util.Objects;

/** Registers health and readiness endpoints. */
public final class Health {
    private Health() {
    }

    /**
     * Registers GET probes that return JSON with a {@code status} property and
     * {@code Cache-Control: no-store}. Liveness always returns 200 with
     * {@code live}. Readiness evaluates the check on each request and returns
     * 200 with {@code ready} on success, or 503 with {@code unavailable} if the
     * check returns false or throws an exception.
     *
     * @param router the router to configure
     * @param livenessPath the liveness endpoint path
     * @param readinessPath the readiness endpoint path
     * @param readiness the dependency check to run for readiness requests
     * @throws IllegalArgumentException if either route is invalid or already registered
     */
    public static void mount(Router router, String livenessPath, String readinessPath, Readiness readiness) {
        Objects.requireNonNull(readiness);
        router.get(livenessPath, request -> status(200, "live"));
        router.get(readinessPath, request -> {
            try {
                if (readiness.isReady()) {
                    return status(200, "ready");
                }
            } catch (Exception exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
            return status(503, "unavailable");
        });
    }

    private static Response status(int code, String status) {
        return Response.json(code, Map.of("status", status)).withHeader("Cache-Control", "no-store");
    }

    /** Checks whether the application is ready to receive traffic. */
    @FunctionalInterface
    public interface Readiness {
        /**
         * Checks whether the application is ready to receive traffic.
         *
         * @return true when ready
         * @throws Exception if the check cannot complete, resulting in an unavailable response
         */
        boolean isReady() throws Exception;
    }
}
