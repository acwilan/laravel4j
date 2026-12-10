package example.app;

import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;

import java.util.Map;

final class Routes {
    private Routes() {
    }

    static void register(Router router) {
        router.get("/api/status", request -> Response.json(200, Map.of("status", "ok")));
    }
}
