package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CommandsTest {
    private final StringWriter out = new StringWriter();
    private final StringWriter errors = new StringWriter();
    private final PrintWriter err = new PrintWriter(errors, true);
    private final Environment environment = new Environment(Map.of("HTTP_PORT", "invalid"));

    @Test
    void listsCommandsWithRootHelp() {
        // Given
        var prompts = new Prompts(null, err);

        // When
        int status = run(prompts, "--help");

        // Then
        assertThat(status).isZero();
        assertThat(out.toString()).contains("Usage:", "Commands:", "serve", "migrate:status", "db:seed", "assign-task", "queue:work",
                "make:controller", "make:middleware", "make:provider", "make:test", "schedule:run");
        assertThat(errors.toString()).isEmpty();
    }

    @Test
    void runsAnEmptyScheduleWithoutConnectingToStorage() {
        // Given
        var prompts = new Prompts(null, err);

        // When
        int status = run(prompts, "schedule:run");

        // Then
        assertThat(status).isZero();
        assertThat(errors.toString()).isEmpty();
    }

    @Test
    void showsOptionsWithCommandHelp() {
        // Given
        var prompts = new Prompts(null, err);

        // When
        int status = run(prompts, "help", "serve");

        // Then
        assertThat(status).isZero();
        assertThat(out.toString()).contains("--host", "--port", "--no-interaction");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "zzzzzzzzzzzz|Unmatched argument",
            "serve --port nope|Invalid value for option",
            "serve --port 65536|Port must be between",
            "serve --port -1|Port must be between",
            "serve --unknown|Unknown option",
            "migrate extra|Unmatched argument",
            "queue:work --lease-seconds 0|Lease and poll interval must be positive",
            "queue:work --poll-ms -1|Lease and poll interval must be positive",
            "make:controller|Missing required parameter",
            "make:provider ../Outside|Expected a simple or qualified Java class name",
            "assign-task 1-1-1-1-1 owner@example.test|Task ID must be a UUID"
    })
    void reportsBadArgumentsAsUsageErrors(String arguments, String message) {
        // Given
        var prompts = new Prompts(question -> { throw new AssertionError(question); }, err);

        // When
        int status = run(prompts, arguments.split(" "));

        // Then
        assertThat(status).isEqualTo(2);
        assertThat(errors.toString()).contains(message, "Usage:");
    }

    @Test
    void usesTypedServerOverridesBeforeReadingEnvironment() {
        // Given
        var overrides = new Environment(Map.of("HTTP_HOST", "", "HTTP_PORT", "invalid"));

        // When
        var settings = Settings.from(overrides, "localhost", 0);

        // Then
        assertThat(settings.host()).isEqualTo("localhost");
        assertThat(settings.port()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"--no-interaction db:seed", "db:seed --no-interaction", "db:seed -n"})
    void explicitNoninteractiveModeNeverReadsInput(String arguments) {
        // Given
        var prompts = new Prompts(question -> { throw new AssertionError(question); }, err);

        // When
        int status = run(prompts, arguments.split(" "));

        // Then
        assertThat(status).isEqualTo(2);
        assertThat(errors.toString()).contains("Missing ACCOUNT-EMAIL.");
    }

    @Test
    void failsOnMissingInputWithoutATerminal() {
        // Given
        var prompts = new Prompts(null, err);

        // When
        int status = run(prompts, "db:seed");

        // Then
        assertThat(status).isEqualTo(2);
        assertThat(errors.toString()).contains("Missing ACCOUNT-EMAIL.");
    }

    @Test
    void retriesInvalidPromptInputAndStopsAtEndOfInput() {
        // Given
        var answers = new ArrayDeque<>(List.of("invalid", "01234567-89ab-cdef-0123-456789abcdef", "  "));
        var questions = new ArrayList<String>();
        var prompts = new Prompts(question -> {
            questions.add(question);
            return answers.poll();
        }, err);

        // When
        int status = run(prompts, "assign-task");

        // Then
        assertThat(status).isEqualTo(2);
        assertThat(questions).containsExactly("Task ID", "Task ID", "Account email", "Account email");
        assertThat(errors.toString()).contains("Task ID must be a UUID.", "Account email must not be blank.",
                "Input ended before ACCOUNT-EMAIL was provided.");
    }

    @Test
    void returnsValidatedPromptInput() {
        // Given
        var prompts = new Prompts(question -> "42", err);

        // When
        int value = prompts.required(null, "COUNT", "Count", true, Integer::parseInt);

        // Then
        assertThat(value).isEqualTo(42);
        assertThat(errors.toString()).isEmpty();
    }

    @Test
    void reportsOperationalFailureWithExitOne() {
        // Given
        var prompts = new Prompts(null, err);

        // When
        int status = run(prompts, "serve");

        // Then
        assertThat(status).isOne();
        assertThat(errors.toString()).contains("Invalid environment variable HTTP_PORT");
    }

    private int run(Prompts prompts, String... args) {
        return Main.run(args, environment, prompts, new PrintWriter(out, true), err);
    }
}
