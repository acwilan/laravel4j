package example.tasks;

import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth.User;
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
        var inertia = new Inertia(assets, "Tasks");
        var authorization = new Authorization<User, TaskPolicy.Ability>();
        authorization.register(Tasks.OwnedTask.class, new TaskPolicy());
        new AccountRoutes(database.auth(), inertia).register(router);
        new TaskRoutes(database.tasks(), inertia, validation, database.auth(), authorization).register(router);
    }

    @Override
    public void close() {
        if (validation != null) {
            validation.close();
        }
    }
}
