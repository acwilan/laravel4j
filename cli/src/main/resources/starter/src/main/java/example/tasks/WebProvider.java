package example.tasks;

import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.ServiceProvider;
import io.github.acwilan.laravel4j.core.Validation;
import io.github.acwilan.laravel4j.inertia.Inertia;
import io.github.acwilan.laravel4j.inertia.ViteAssets;

import java.io.IOException;

final class WebProvider implements ServiceProvider {
    private final DatabaseProvider database;
    private Validation validation;
    private ViteAssets assets;

    WebProvider(DatabaseProvider database) {
        this.database = database;
    }

    @Override
    public void register() throws IOException {
        assets = ViteAssets.load(WebProvider.class.getClassLoader(), "web", "frontend/main.tsx");
        validation = new Validation();
    }

    @Override
    public void boot(Router router) {
        assets.mount(router);
        new TaskRoutes(database.tasks(), new Inertia(assets, "Tasks"), validation).register(router);
    }

    @Override
    public void close() {
        if (validation != null) {
            validation.close();
        }
    }
}
