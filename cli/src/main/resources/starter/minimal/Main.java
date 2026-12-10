package example.app;

import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Router;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        String host = System.getenv().getOrDefault("HTTP_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getenv().getOrDefault("HTTP_PORT", "8080"));

        var router = new Router();
        Routes.register(router);
        try (Application app = Application.start(host, port, router)) {
            app.join();
        }
    }
}
