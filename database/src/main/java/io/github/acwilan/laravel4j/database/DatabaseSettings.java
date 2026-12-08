package io.github.acwilan.laravel4j.database;

import io.github.acwilan.laravel4j.core.Environment;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

public record DatabaseSettings(String jdbcUrl, String user, String password) {
    private static final String JDBC_PREFIX = "jdbc:postgresql:";

    @Override
    public String toString() {
        return "DatabaseSettings[redacted]";
    }

    public static DatabaseSettings postgres(Environment environment, DatabaseSettings defaults) {
        return new DatabaseSettings(
                environment.getOrDefault("DB_URL", defaults.jdbcUrl(), DatabaseSettings::jdbcUrl),
                environment.getOrDefault("DB_USER", defaults.user(), DatabaseSettings::nonBlank),
                environment.getOrDefault("DB_PASSWORD", defaults.password(), Function.identity()));
    }

    public static int poolSize(Environment environment, int defaultSize) {
        return environment.getOrDefault("DB_POOL_SIZE", Integer.toString(defaultSize),
                value -> integer(value, 1, Integer.MAX_VALUE));
    }

    private static String nonBlank(String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    private static int integer(String value, int minimum, int maximum) {
        int number = Integer.parseInt(value);
        if (number < minimum || number > maximum) {
            throw new IllegalArgumentException();
        }
        return number;
    }

    private static String jdbcUrl(String value) {
        if (!value.startsWith(JDBC_PREFIX)) {
            throw new IllegalArgumentException();
        }
        int queryStart = value.indexOf('?');
        String address = value.substring(JDBC_PREFIX.length(), queryStart < 0 ? value.length() : queryStart);
        if (address.startsWith("//") && !address.equals("//")) {
            int databaseStart = address.indexOf('/', 2);
            if (databaseStart < 0 || address.indexOf('/', databaseStart + 1) >= 0) {
                throw new IllegalArgumentException();
            }
            for (String host : address.substring(2, databaseStart).split(",")) {
                int portStart = host.lastIndexOf(':');
                if (portStart > host.lastIndexOf(']')) {
                    integer(host.substring(portStart + 1), 1, 65_535);
                }
            }
        } else if (address.startsWith("/") && !address.startsWith("//")) {
            throw new IllegalArgumentException();
        }
        // Validate escapes here so the driver cannot log a malformed URL during startup.
        URLDecoder.decode(value.substring(JDBC_PREFIX.length()), StandardCharsets.UTF_8);
        return value;
    }
}
