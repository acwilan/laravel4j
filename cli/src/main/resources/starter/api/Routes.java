package example.app;

import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;

import java.util.Map;

/** Registers the JSON status endpoint at {@code /api/status}. */
final class Routes {
    private Routes() {
    }

    static void register(Router router) {
        router.get("/api/status", request -> Response.json(200, Map.of("status", "ok")));
    }
}
