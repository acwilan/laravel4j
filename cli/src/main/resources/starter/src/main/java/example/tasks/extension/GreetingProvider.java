package example.tasks.extension;

import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.ServiceProvider;

/** Minimal extension whose route is mounted by the application's provider list. */
public final class GreetingProvider implements ServiceProvider {
    /** Completes the registration phase without allocating resources. */
    @Override
    public void register() {
    }

    /**
     * Mounts the text greeting at {@code /extensions/greeting}.
     *
     * @param router the application router
     */
    @Override
    public void boot(Router router) {
        router.get("/extensions/greeting", request -> Response.text(200, "Hello from the greeting extension."));
    }
}
