package io.github.acwilan.laravel4j.core;

import java.util.Map;
import java.util.Objects;

/** Registers health and readiness endpoints. */
public final class Health {
    private Health() {
    }

    /** Mounts independent liveness and readiness probes with an application-supplied readiness check. */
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
        /** Returns whether the dependency or service is ready. */
        boolean isReady() throws Exception;
    }
}
