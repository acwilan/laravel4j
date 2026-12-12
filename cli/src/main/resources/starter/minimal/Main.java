package example.app;

import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Router;

/** Starts the generated application with the routes registered by {@link Routes}. */
public final class Main {
    private Main() {
    }

    /**
     * Starts the HTTP server and waits for it to stop.
     *
     * @param args unused command-line arguments
     * @throws Exception if startup fails or the server wait is interrupted
     */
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
