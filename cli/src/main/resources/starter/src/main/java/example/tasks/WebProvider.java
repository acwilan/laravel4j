package example.tasks;

import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.Health;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth.User;
import io.github.acwilan.laravel4j.core.ServiceProvider;
import io.github.acwilan.laravel4j.core.Validation;
import io.github.acwilan.laravel4j.inertia.Inertia;
import io.github.acwilan.laravel4j.inertia.ViteAssets;
import io.github.acwilan.laravel4j.inertia.Views;
import io.github.acwilan.laravel4j.messaging.MailTransport;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Registers the routed web interface and middleware for the Tasks application. */
final class WebProvider implements ServiceProvider {
    private final DatabaseProvider database;
    private final String origin;
    private final MailTransport mailer;
    private final String ssrEndpoint;
    private Validation validation;
    private AccountRoutes accounts;
    private ViteAssets assets;

    WebProvider(DatabaseProvider database, String origin, MailTransport mailer) {
        this(database, origin, mailer, "");
    }

    WebProvider(DatabaseProvider database, String origin, MailTransport mailer, String ssrEndpoint) {
        this.database = database;
        this.origin = origin;
        this.mailer = mailer;
        this.ssrEndpoint = ssrEndpoint;
    }

    @Override
    public void register() throws IOException {
        assets = ViteAssets.load(WebProvider.class.getClassLoader(), "web", "{{BROWSER_ENTRY}}");
        validation = new Validation();
    }

    @Override
    public void boot(Router router) {
        Health.mount(router, "/health/live", "/health/ready", database::isReady);
        assets.mount(router);
        var views = new Views(WebProvider.class.getClassLoader(), "views", assets);
        router.get("/about", request -> views.render("about.ftlh", Map.of("title", "Tasks & Laravel4j")));
        var inertia = ssrEndpoint.isBlank() ? new Inertia(assets, "Tasks")
                : new Inertia(assets, "Tasks", URI.create(ssrEndpoint));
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
