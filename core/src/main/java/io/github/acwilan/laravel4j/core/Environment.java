package io.github.acwilan.laravel4j.core;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** An immutable source of environment values for application settings. */
public final class Environment {
    private final Map<String, String> values;

    /** Creates an environment from the supplied values. */
    public Environment(Map<String, String> values) {
        this.values = Map.copyOf(values);
    }

    /** Reads the current process environment. */
    public static Environment system() {
        return new Environment(System.getenv());
    }

    /** Reads a required nonblank value and converts it to the application's type. */
    public <T> T required(String name, Function<String, T> parser) {
        String value = values.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing environment variable " + name);
        }
        return parse(name, value, parser);
    }

    /** Uses the default only when the variable is absent. */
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
