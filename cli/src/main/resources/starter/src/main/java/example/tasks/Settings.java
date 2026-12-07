package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

record Settings(String host, int port, Database database, int poolSize, Mail mail) {
    static Settings from(Environment environment) {
        return new Settings(
                environment.getOrDefault("HTTP_HOST", "127.0.0.1", Settings::nonBlank),
                environment.getOrDefault("HTTP_PORT", "8080", value -> integer(value, 0, 65_535)),
                Database.from(environment),
                environment.getOrDefault("DB_POOL_SIZE", "10", value -> integer(value, 1, Integer.MAX_VALUE)),
                Mail.from(environment));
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

    record Mail(String origin, String host, int port, String from, String username, String password,
                boolean startTls) {
        @Override
        public String toString() {
            return "Mail[redacted]";
        }

        static Mail from(Environment environment) {
            String username = environment.getOrDefault("SMTP_USERNAME", "", Function.identity());
            boolean startTls = environment.getOrDefault("SMTP_STARTTLS", "false", value -> switch (value) {
                case "true" -> true;
                case "false" -> false;
                default -> throw new IllegalArgumentException();
            });
            if (!username.isEmpty() && !startTls) {
                throw new IllegalArgumentException("SMTP_USERNAME requires SMTP_STARTTLS=true");
            }
            return new Mail(
                    environment.getOrDefault("APP_URL", "http://127.0.0.1:8080", Mail::origin),
                    environment.getOrDefault("SMTP_HOST", "127.0.0.1", Settings::nonBlank),
                    environment.getOrDefault("SMTP_PORT", "1025", value -> integer(value, 1, 65_535)),
                    environment.getOrDefault("MAIL_FROM", "tasks@example.test", Settings::nonBlank),
                    username, environment.getOrDefault("SMTP_PASSWORD", "", Function.identity()), startTls);
        }

        private static String origin(String value) {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !uri.getRawPath().matches("/?")
                    || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
                throw new IllegalArgumentException();
            }
            return uri.getScheme() + "://" + uri.getRawAuthority();
        }
    }

    record Database(String jdbcUrl, String user, String password) {
        private static final String JDBC_PREFIX = "jdbc:postgresql:";

        @Override
        public String toString() {
            return "Database[redacted]";
        }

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
    }
}
