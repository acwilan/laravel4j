package io.github.acwilan.laravel4j.database;

import io.github.acwilan.laravel4j.core.Environment;
import org.jooq.SQLDialect;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Function;

/**
 * JDBC connection settings used by {@link Database}.
 *
 * @param jdbcUrl JDBC connection URL
 * @param user JDBC username
 * @param password JDBC password
 */
public record DatabaseSettings(String jdbcUrl, String user, String password) {
    private static final String JDBC_PREFIX = "jdbc:postgresql:";

    /**
     * Returns a redacted description.
     *
     * @return a constant description that omits all connection settings
     */
    @Override
    public String toString() {
        return "DatabaseSettings[redacted]";
    }

    /**
     * Loads PostgreSQL settings from {@code DB_URL}, {@code DB_USER}, and {@code DB_PASSWORD}.
     *
     * @param environment configuration source
     * @param defaults values to use for absent variables
     * @return the resolved PostgreSQL settings
     */
    public static DatabaseSettings postgres(Environment environment, DatabaseSettings defaults) {
        return new DatabaseSettings(
                environment.getOrDefault("DB_URL", defaults.jdbcUrl(), DatabaseSettings::jdbcUrl),
                environment.getOrDefault("DB_USER", defaults.user(), DatabaseSettings::nonBlank),
                environment.getOrDefault("DB_PASSWORD", defaults.password(), Function.identity()));
    }

    /**
     * Loads a named connection from {@code DB_<NAME>_URL}, {@code DB_<NAME>_USER},
     * and {@code DB_<NAME>_PASSWORD}, using an uppercase name in the variable prefix.
     * The URL is required. Absent credentials default to empty strings.
     *
     * @param environment configuration source
     * @param name lowercase ASCII name starting with a letter, followed by letters, digits, or underscores
     * @return the resolved settings
     * @throws IllegalArgumentException if the name is invalid
     */
    public static DatabaseSettings named(Environment environment, String name) {
        if (!name.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("Connection names must use lowercase ASCII letters, digits or underscores");
        }
        String prefix = "DB_" + name.toUpperCase(Locale.ROOT);
        return new DatabaseSettings(
                environment.required(prefix + "_URL", DatabaseSettings::supportedUrl),
                environment.getOrDefault(prefix + "_USER", "", Function.identity()),
                environment.getOrDefault(prefix + "_PASSWORD", "", Function.identity()));
    }

    /**
     * Infers the dialect from a PostgreSQL, SQLite, MySQL, MariaDB, or SQL Server JDBC URL.
     * SQL Server uses {@link SQLDialect#DEFAULT} with the open-source jOOQ edition.
     *
     * @return the inferred dialect
     * @throws IllegalArgumentException if the URL cannot identify a supported JDBC backend
     */
    public SQLDialect dialect() {
        return dialect(jdbcUrl);
    }

    /**
     * Reads a positive pool size from {@code DB_POOL_SIZE}.
     *
     * @param environment configuration source
     * @param defaultSize pool size if the variable is absent
     * @return the configured or default pool size
     */
    public static int poolSize(Environment environment, int defaultSize) {
        return environment.getOrDefault("DB_POOL_SIZE", Integer.toString(defaultSize),
                value -> integer(value, 1, Integer.MAX_VALUE));
    }

    private static String supportedUrl(String value) {
        if (dialect(value) == SQLDialect.POSTGRES) {
            return jdbcUrl(value);
        }
        return value;
    }

    private static SQLDialect dialect(String value) {
        String[] parts = value.split(":", 3);
        if (parts.length == 3 && parts[0].equals("jdbc") && !parts[2].isBlank()) {
            return switch (parts[1]) {
                case "postgresql" -> SQLDialect.POSTGRES;
                case "sqlite" -> SQLDialect.SQLITE;
                case "mysql" -> SQLDialect.MYSQL;
                case "mariadb" -> SQLDialect.MARIADB;
                // SQL Server-specific rendering is unavailable in jOOQ Open Source.
                case "sqlserver" -> SQLDialect.DEFAULT;
                default -> throw new IllegalArgumentException("Unsupported JDBC URL");
            };
        }
        throw new IllegalArgumentException("Unsupported JDBC URL");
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
