package io.github.acwilan.laravel4j.core;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** An immutable source of environment values for application settings. */
public final class Environment {
    private final Map<String, String> values;

    /**
     * Takes an immutable snapshot of environment values.
     *
     * @param values the variable names and values to copy
     */
    public Environment(Map<String, String> values) {
        this.values = Map.copyOf(values);
    }

    /**
     * Reads the current process environment.
     *
     * @return a snapshot of the process environment
     */
    public static Environment system() {
        return new Environment(System.getenv());
    }

    /**
     * Reads a required nonblank value.
     * Parser failures are reported by variable name without exposing the raw
     * value or the parser exception.
     *
     * @param <T> the application setting type
     * @param name the environment variable name
     * @param parser the conversion function, which must return a non-null result
     * @return the parsed setting
     * @throws IllegalArgumentException if the value is absent or blank, or parsing fails
     */
    public <T> T required(String name, Function<String, T> parser) {
        String value = values.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing environment variable " + name);
        }
        return parse(name, value, parser);
    }

    /**
     * Reads a value, using the fallback only when the variable is absent.
     * Parser failures are reported by variable name without exposing the raw
     * value or the parser exception.
     *
     * @param <T> the application setting type
     * @param name the environment variable name
     * @param fallback the raw value to parse when the variable is absent
     * @param parser the conversion function, which must return a non-null result
     * @return the parsed setting
     * @throws IllegalArgumentException if parsing fails
     */
    public <T> T getOrDefault(String name, String fallback, Function<String, T> parser) {
        return parse(name, values.getOrDefault(name, fallback), parser);
    }

    private static <T> T parse(String name, String value, Function<String, T> parser) {
        Objects.requireNonNull(parser, "parser");
        try {
            return Objects.requireNonNull(parser.apply(value));
        } catch (RuntimeException ignored) {
            // Parser messages and causes can include the supplied value.
            throw new IllegalArgumentException("Invalid environment variable " + name);
        }
    }
}
