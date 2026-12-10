package example.tasks;

import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.Health;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth.User;
import io.github.acwilan.laravel4j.core.ServiceProvider;
import io.github.acwilan.laravel4j.core.Validation;
import io.github.acwilan.laravel4j.inertia.Inertia;
import io.github.acwilan.laravel4j.inertia.ViteAssets;
import io.github.acwilan.laravel4j.messaging.MailTransport;

import java.io.IOException;

final class WebProvider implements ServiceProvider {
    private final DatabaseProvider database;
    private final String origin;
    private final MailTransport mailer;
    private Validation validation;
    private AccountRoutes accounts;
    private ViteAssets assets;

    WebProvider(DatabaseProvider database, String origin, MailTransport mailer) {
        this.database = database;
        this.origin = origin;
        this.mailer = mailer;
    }

    @Override
    public void register() throws IOException {
        assets = ViteAssets.load(WebProvider.class.getClassLoader(), "web", "frontend/main.tsx");
        validation = new Validation();
    }

    @Override
    public void boot(Router router) {
        Health.mount(router, "/health/live", "/health/ready", database::isReady);
        assets.mount(router);
        var inertia = new Inertia(assets, "Tasks");
        var authorization = new Authorization<User, TaskPolicy.Ability>();
        authorization.register(Tasks.OwnedTask.class, new TaskPolicy());
        accounts = new AccountRoutes(database.auth(), database.links(), inertia, origin, mailer);
        accounts.register(router);
        new TaskRoutes(database.tasks(), inertia, validation, database.auth(), authorization).register(router);
    }

    @Override
    public void close() {
        if (accounts != null) {
            accounts.close();
        }
        if (validation != null) {
            validation.close();
        }
    }
}
