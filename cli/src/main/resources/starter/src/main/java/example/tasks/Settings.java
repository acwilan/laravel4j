package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

record Settings(String host, int port, Database database, int poolSize) {
    static Settings from(Environment environment) {
        return new Settings(
                environment.getOrDefault("HTTP_HOST", "127.0.0.1", Settings::nonBlank),
                environment.getOrDefault("HTTP_PORT", "8080", value -> integer(value, 0, 65_535)),
                Database.from(environment),
                environment.getOrDefault("DB_POOL_SIZE", "10", value -> integer(value, 1, Integer.MAX_VALUE)));
    }

    private static int integer(String value, int minimum, int maximum) {
        int number = Integer.parseInt(value);
        if (number < minimum || number > maximum) {
            throw new IllegalArgumentException();
        }
        return number;
    }

    private static String nonBlank(String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    record Database(String jdbcUrl, String user, String password) {
        private static final String JDBC_PREFIX = "jdbc:postgresql:";

        static Database from(Environment environment) {
            return new Database(
                    environment.getOrDefault("DB_URL", "jdbc:postgresql://127.0.0.1:5432/laravel4j", Database::jdbcUrl),
                    environment.getOrDefault("DB_USER", "laravel4j", Settings::nonBlank),
                    environment.getOrDefault("DB_PASSWORD", "laravel4j", Function.identity()));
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

        @Override
        public String toString() {
            return "Database[redacted]";
        }
    }
}
