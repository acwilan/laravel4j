package example.app;

import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.inertia.Views;

import java.util.Map;

final class Routes {
    private Routes() {
    }

    static void register(Router router) {
        var views = new Views(Routes.class.getClassLoader(), "views");
        router.get("/", request -> views.render("home.ftlh", Map.of("title", "Welcome to Laravel4j")));
    }
}
