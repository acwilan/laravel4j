package example.tasks;

import example.tasks.extension.GreetingProvider;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.jooq.SQLDialect;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.ScopeType;
import picocli.CommandLine.Spec;

import java.io.Console;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Function;

@Command(name = "java -jar <app>.jar", description = "Run the Tasks application.")
public final class Main implements Callable<Integer> {
    private final Environment environment;
    private final Prompts prompts;

    @Option(names = {"-n", "--no-interaction"}, scope = ScopeType.INHERIT,
            description = "Require all inputs on the command line.")
    private boolean noInteraction;

    @Option(names = {"-h", "--help"}, scope = ScopeType.INHERIT, usageHelp = true,
            description = "Show usage for this command.")
    private boolean help;

    @Spec
    private CommandSpec command;

    private Main(Environment environment, Prompts prompts) {
        this.environment = environment;
        this.prompts = prompts;
    }

    public static void main(String[] args) {
        Console console = System.console();
        PrintWriter out = new PrintWriter(System.out, true);
        PrintWriter err = new PrintWriter(System.err, true);
        Function<String, String> readLine = console != null && console.isTerminal()
                ? question -> console.readLine("%s: ", question)
                : null;
        int status = run(args, Environment.system(), new Prompts(readLine, err), out, err);
        if (status != 0) {
            System.exit(status);
        }
    }

    @Override
    public Integer call() throws Exception {
        return serveCommand(null, null);
    }

    static int run(String[] args, Environment environment, Prompts prompts, PrintWriter out, PrintWriter err) {
        var commandLine = new CommandLine(new Main(environment, prompts))
                .setExpandAtFiles(false)
                .setOut(out)
                .setErr(err)
                .setExecutionExceptionHandler((exception, command, result) -> {
                    command.getErr().println("Error: " + exception.getMessage());
                    return CommandLine.ExitCode.SOFTWARE;
                });
        return commandLine.execute(args);
    }

    @Command(name = "help", description = "Show help for an application command.")
    void help(
            @Parameters(index = "0", arity = "0..1", paramLabel = "COMMAND",
                    description = "Command to describe.") String name) {
        var root = command.commandLine();
        var target = name == null ? root : root.getSubcommands().get(name);
        if (target == null) {
            throw invalid("Unknown command: " + name);
        }
        target.usage(root.getOut());
    }

    @Command(name = "serve", description = "Start the HTTP server (default command).")
    int serveCommand(
            @Option(names = "--host", paramLabel = "HOST", description = "Bind address (overrides HTTP_HOST).")
            String host,
            @Option(names = "--port", paramLabel = "PORT", description = "Port from 0 to 65535 (overrides HTTP_PORT).")
            Integer port) throws Exception {
        if (host != null && host.isBlank()) {
            throw invalid("Host must not be blank.");
        }
        if (port != null && (port < 0 || port > 65_535)) {
            throw invalid("Port must be between 0 and 65535.");
        }
        serve(Settings.from(environment, host, port));
        return CommandLine.ExitCode.OK;
    }

    @Command(name = "migrate", description = "Apply pending database migrations.")
    void migrate() {
        flyway().load().migrate();
    }

    @Command(name = "migrate:status", description = "List database migrations.")
    void migrationStatus() {
        printMigrationStatus(flyway().load());
    }

    @Command(name = "migrate:validate", description = "Validate applied migrations.")
    int migrationValidation() {
        return validateMigrations(flyway().createSchemas(false).ignoreMigrationPatterns("*:pending").load())
                ? CommandLine.ExitCode.OK : CommandLine.ExitCode.SOFTWARE;
    }

    @Command(name = "queue:work", description = "Process jobs from the PostgreSQL queue.")
    void workQueue(
            @Option(names = "--once", description = "Poll once and exit.") boolean once,
            @Option(names = "--lease-seconds", defaultValue = "90", description = "Lease duration in seconds.")
            int leaseSeconds,
            @Option(names = "--poll-ms", defaultValue = "1000", description = "Idle poll interval in milliseconds.")
            int pollMillis) throws InterruptedException {
        if (leaseSeconds < 1 || pollMillis < 1) {
            throw invalid("Lease and poll interval must be positive.");
        }
        try (var database = new Database(Settings.database(environment), 1, SQLDialect.POSTGRES)) {
            var tasks = new Tasks(database);
            var worker = new QueueWorker(new PostgresQueue(database.sql()),
                    Map.of("task.complete", job -> tasks.completeFromQueue(UUID.fromString(job.payload()))),
                    Duration.ofSeconds(leaseSeconds));
            if (once) {
                worker.workOne();
            } else {
                worker.run(Duration.ofMillis(pollMillis));
            }
        }
    }

    @Command(name = "db:seed", description = "Seed demo tasks for an existing account.")
    void seed(
            @Parameters(index = "0", arity = "0..1", paramLabel = "ACCOUNT-EMAIL",
                    description = "Email of the account that owns the demo tasks.") String email) {
        String account = input(email, "ACCOUNT-EMAIL", "Account email", Main::accountEmail);
        try (var database = new Database(Settings.database(environment), 1, SQLDialect.POSTGRES)) {
            DemoSeeder.seed(database, account);
        }
        command.commandLine().getOut().println("Demo tasks seeded.");
    }

    @Command(name = "assign-task", description = "Assign an unowned task to an account.")
    void assign(
            @Parameters(index = "0", arity = "0..1", paramLabel = "TASK-ID", description = "UUID of the task.") String id,
            @Parameters(index = "1", arity = "0..1", paramLabel = "ACCOUNT-EMAIL", description = "Email of the owner.")
            String email) throws SQLException {
        UUID task = input(id, "TASK-ID", "Task ID", Main::taskId);
        String account = input(email, "ACCOUNT-EMAIL", "Account email", Main::accountEmail);
        assignTask(Settings.database(environment), task, account);
    }

    @Command(name = "make:controller", description = "Generate a Java controller.")
    void makeController(
            @Parameters(index = "0", paramLabel = "NAME", description = "Simple or qualified Java class name.")
            String name) throws IOException {
        generate(SourceGenerator.Kind.CONTROLLER, name);
    }

    @Command(name = "make:middleware", description = "Generate a Java middleware.")
    void makeMiddleware(
            @Parameters(index = "0", paramLabel = "NAME", description = "Simple or qualified Java class name.")
            String name) throws IOException {
        generate(SourceGenerator.Kind.MIDDLEWARE, name);
    }

    @Command(name = "make:provider", description = "Generate a Java provider.")
    void makeProvider(
            @Parameters(index = "0", paramLabel = "NAME", description = "Simple or qualified Java class name.")
            String name) throws IOException {
        generate(SourceGenerator.Kind.PROVIDER, name);
    }

    @Command(name = "make:test", description = "Generate a Java test.")
    void makeTest(
            @Parameters(index = "0", paramLabel = "NAME", description = "Simple or qualified Java class name.")
            String name) throws IOException {
        generate(SourceGenerator.Kind.TEST, name);
    }

    private void generate(SourceGenerator.Kind kind, String name) throws IOException {
        Path path;
        try {
            path = SourceGenerator.create(Path.of(""), kind, name);
        } catch (IllegalArgumentException exception) {
            throw invalid(exception.getMessage());
        }
        command.commandLine().getOut().println("Created " + path);
    }

    private <T> T input(String value, String label, String question, Function<String, T> parser) {
        try {
            return prompts.required(value, label, question, !noInteraction, parser);
        } catch (IllegalArgumentException exception) {
            throw invalid(exception.getMessage());
        }
    }

    private ParameterException invalid(String message) {
        var subcommand = command.commandLine().getParseResult().subcommand();
        return new ParameterException(subcommand.commandSpec().commandLine(), message);
    }

    private FluentConfiguration flyway() {
        var database = Settings.database(environment);
        return Flyway.configure().dataSource(database.jdbcUrl(), database.user(), database.password());
    }

    private static String accountEmail(String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("Account email must not be blank.");
        }
        return value.strip().toLowerCase(Locale.ROOT);
    }

    private static UUID taskId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // Report the same error for malformed and noncanonical UUIDs.
        }
        throw new IllegalArgumentException("Task ID must be a UUID.");
    }

    private void printMigrationStatus(Flyway flyway) {
        command.commandLine().getOut().printf("%-10s %-22s %s%n", "Version", "State", "Description");
        for (var migration : flyway.info().all()) {
            String version = migration.getVersion() == null ? "-" : migration.getVersion().toString();
            command.commandLine().getOut().printf("%-10s %-22s %s%n", version, migration.getState().getDisplayName(), migration.getDescription());
        }
    }

    private boolean validateMigrations(Flyway flyway) {
        var result = flyway.validateWithResult();
        if (result.validationSuccessful) {
            command.commandLine().getOut().println("Migration validation passed.");
        } else {
            command.commandLine().getErr().println(result.errorDetails.errorMessage);
            if (!result.invalidMigrations.isEmpty()) {
                command.commandLine().getErr().println(result.getAllErrorMessages());
            }
        }
        return result.validationSuccessful;
    }

    private void assignTask(DatabaseSettings database, UUID id, String email) throws SQLException {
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
        command.commandLine().getOut().println("Task assigned.");
    }

    private void serve(Settings settings) throws Exception {
        var database = new DatabaseProvider(settings.database(), settings.poolSize());
        var providers = List.of(database,
                new WebProvider(database, settings.mail().origin(), Mailer.smtp(settings.mail())),
                new GreetingProvider());
        try (Application app = Application.start(settings.host(), settings.port(), providers)) {
            Thread shutdown = Thread.ofPlatform().unstarted(() -> stop(app));
            Runtime.getRuntime().addShutdownHook(shutdown);
            command.commandLine().getOut().printf("Listening on http://%s:%d%n", settings.host(), app.port());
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
}
