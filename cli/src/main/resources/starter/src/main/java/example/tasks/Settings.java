package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import io.github.acwilan.laravel4j.messaging.SmtpTransport;

import java.net.URI;
import java.util.function.Function;

/**
 * Application configuration for HTTP, database, mail and rendering.
 *
 * @param host HTTP bind address
 * @param port HTTP port, or zero to assign one automatically
 * @param database PostgreSQL connection settings
 * @param poolSize maximum database pool size
 * @param mail mail delivery and public link settings
 * @param ssrEndpoint Inertia rendering endpoint, or an empty string for client-side rendering
 */
record Settings(String host, int port, DatabaseSettings database, int poolSize, Mail mail, String ssrEndpoint) {
    static Settings from(Environment environment) {
        return from(environment, null, null);
    }

    static Settings from(Environment environment, String host, Integer port) {
        return new Settings(
                host != null ? host : environment.getOrDefault("HTTP_HOST", "127.0.0.1", Settings::nonBlank),
                port != null ? port : environment.getOrDefault("HTTP_PORT", "8080", value -> integer(value, 0, 65_535)),
                database(environment),
                DatabaseSettings.poolSize(environment, 10),
                Mail.from(environment),
                environment.getOrDefault("INERTIA_SSR_ENDPOINT", "", Function.identity()));
    }

    static DatabaseSettings database(Environment environment) {
        return DatabaseSettings.postgres(environment, new DatabaseSettings(
                "jdbc:postgresql://127.0.0.1:5432/laravel4j", "laravel4j", "laravel4j"));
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

    /**
     * Mail delivery and public link settings for the Tasks app.
     *
     * @param origin public application origin used to construct account links
     * @param host SMTP server hostname
     * @param port SMTP server port
     * @param from sender email address
     * @param username SMTP username, or an empty string for unauthenticated delivery
     * @param password SMTP password
     * @param startTls whether to enable STARTTLS
     */
    record Mail(String origin, String host, int port, String from, String username, String password,
                boolean startTls) {
        @Override
        public String toString() {
            return "Mail[redacted]";
        }

        SmtpTransport transport() {
            return new SmtpTransport(host, port, from, startTls, username, password);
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
}
