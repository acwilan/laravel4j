package example.tasks;

import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Environment;
import org.flywaydb.core.Flyway;

import java.util.List;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "serve" : args[0]) {
            case "migrate" -> {
                if (args.length != 1) {
                    throw usage();
                }
                var database = Settings.Database.from(Environment.system());
                Flyway.configure().dataSource(database.jdbcUrl(), database.user(), database.password())
                        .load().migrate();
            }
            case "serve" -> {
                if (args.length > 1) {
                    throw usage();
                }
                serve(Settings.from(Environment.system()));
            }
            default -> throw usage();
        }
    }

    private static void serve(Settings settings) throws Exception {
        var database = new DatabaseProvider(settings.database(), settings.poolSize());
        var providers = List.of(database, new WebProvider(database, settings.mail().origin(), Mailer.smtp(settings.mail())));
        try (Application app = Application.start(settings.host(), settings.port(), providers)) {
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
