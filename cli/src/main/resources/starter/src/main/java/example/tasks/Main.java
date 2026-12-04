package example.tasks;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.Validation;
import io.github.acwilan.laravel4j.inertia.Inertia;
import io.github.acwilan.laravel4j.inertia.ViteAssets;
import org.flywaydb.core.Flyway;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        Settings settings = Settings.fromEnvironment();
        switch (args.length == 0 ? "serve" : args[0]) {
            case "migrate" -> {
                if (args.length != 1) {
                    throw usage();
                }
                Flyway.configure().dataSource(settings.jdbcUrl(), settings.dbUser(), settings.dbPassword())
                        .load().migrate();
            }
            case "serve" -> {
                if (args.length > 1) {
                    throw usage();
                }
                serve(settings);
            }
            default -> throw usage();
        }
    }

    private static void serve(Settings settings) throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl(settings.jdbcUrl());
        config.setUsername(settings.dbUser());
        config.setPassword(settings.dbPassword());

        try (var database = new HikariDataSource(config); var validation = new Validation()) {
            ViteAssets assets = ViteAssets.load(Main.class.getClassLoader(), "web", "frontend/main.tsx");
            var router = new Router();
            assets.mount(router);
            var tasks = new Tasks(DSL.using(database, SQLDialect.POSTGRES));
            new TaskRoutes(tasks, new Inertia(assets, "Tasks"), validation).register(router);

            try (Application app = Application.start(settings.host(), settings.port(), router)) {
                Thread shutdown = Thread.ofPlatform().unstarted(() -> stop(app));
                Runtime.getRuntime().addShutdownHook(shutdown);
                System.out.printf("Listening on http://%s:%d%n", settings.host(), app.port());
                try {
                    app.join();
                } finally {
                    if (!shutdown.isAlive()) {
                        try {
                            Runtime.getRuntime().removeShutdownHook(shutdown);
                        } catch (IllegalStateException ignored) {
                            // The JVM is already running its shutdown hooks.
                        }
                    }
                }
            }
        }
    }

    private static void stop(Application app) {
        try {
            app.close();
        } catch (Exception exception) {
            System.getLogger(Main.class.getName()).log(System.Logger.Level.ERROR, "Could not stop HTTP server", exception);
        }
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("Usage: java -jar <app>.jar [serve|migrate]");
    }
}
