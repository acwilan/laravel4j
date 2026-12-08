package example.tasks;

import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import org.flywaydb.core.Flyway;
import org.jooq.SQLDialect;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "serve" : args[0]) {
            case "migrate", "migrate:status", "migrate:validate" -> {
                if (args.length != 1) {
                    throw usage();
                }
                var database = Settings.database(Environment.system());
                var flyway = Flyway.configure().dataSource(database.jdbcUrl(), database.user(), database.password());
                switch (args[0]) {
                    case "migrate" -> flyway.load().migrate();
                    case "migrate:status" -> printMigrationStatus(flyway.load());
                    case "migrate:validate" -> {
                        if (!validateMigrations(flyway.createSchemas(false).ignoreMigrationPatterns("*:pending").load())) {
                            System.exit(1);
                        }
                    }
                }
            }
            case "db:seed" -> {
                if (args.length != 2 || args[1].isBlank()) {
                    throw usage();
                }
                var settings = Settings.database(Environment.system());
                try (var database = new Database(settings, 1, SQLDialect.POSTGRES)) {
                    DemoSeeder.seed(database, args[1].strip().toLowerCase(Locale.ROOT));
                }
                System.out.println("Demo tasks seeded.");
            }
            case "assign-task" -> {
                if (args.length != 3) {
                    throw usage();
                }
                var id = UUID.fromString(args[1]);
                if (!id.toString().equalsIgnoreCase(args[1]) || args[2].isBlank()) {
                    throw usage();
                }
                assignTask(Settings.database(Environment.system()), id, args[2].strip().toLowerCase(Locale.ROOT));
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

    private static void printMigrationStatus(Flyway flyway) {
        System.out.printf("%-10s %-22s %s%n", "Version", "State", "Description");
        for (var migration : flyway.info().all()) {
            String version = migration.getVersion() == null ? "-" : migration.getVersion().toString();
            System.out.printf("%-10s %-22s %s%n", version, migration.getState().getDisplayName(), migration.getDescription());
        }
    }

    private static boolean validateMigrations(Flyway flyway) {
        var result = flyway.validateWithResult();
        if (result.validationSuccessful) {
            System.out.println("Migration validation passed.");
        } else {
            System.err.println(result.errorDetails.errorMessage);
            if (!result.invalidMigrations.isEmpty()) {
                System.err.println(result.getAllErrorMessages());
            }
        }
        return result.validationSuccessful;
    }

    private static void assignTask(DatabaseSettings database, UUID id, String email) throws SQLException {
        try (var connection = DriverManager.getConnection(database.jdbcUrl(), database.user(), database.password());
             var update = connection.prepareStatement("""
                     UPDATE tasks SET owner_id = account.id
                     FROM laravel4j_users AS account
                     WHERE tasks.id = ? AND tasks.owner_id IS NULL AND account.email = ?
                     """)) {
            update.setObject(1, id);
            update.setString(2, email);
            if (update.executeUpdate() == 0) {
                throw new IllegalStateException("No task assigned. Check that the task is unowned and the account exists.");
            }
        }
        System.out.println("Task assigned.");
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
        return new IllegalArgumentException("Usage: java -jar <app>.jar "
                + "[serve | migrate | migrate:status | migrate:validate | db:seed <account-email> | assign-task <task-id> <account-email>]");
    }
}
