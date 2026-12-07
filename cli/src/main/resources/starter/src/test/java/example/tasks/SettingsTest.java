package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class SettingsTest {
    @Test
    void usesLocalDefaults() {
        // Given
        var environment = new Environment(Map.of());

        // When
        var settings = Settings.from(environment);

        // Then
        assertThat(settings.host()).isEqualTo("127.0.0.1");
        assertThat(settings.port()).isEqualTo(8080);
        assertThat(settings.poolSize()).isEqualTo(10);
        assertThat(settings.database().jdbcUrl()).isEqualTo("jdbc:postgresql://127.0.0.1:5432/laravel4j");
        assertThat(settings.database().user()).isEqualTo("laravel4j");
        assertThat(settings.database().password()).isEqualTo("laravel4j");
    }

    @Test
    void usesTypedEnvironmentOverrides() {
        // Given
        var environment = new Environment(Map.of(
                "HTTP_HOST", "localhost", "HTTP_PORT", "0",
                "DB_URL", "jdbc:postgresql://[::1]:5433,localhost/test?password=url-secret",
                "DB_USER", "test-user", "DB_PASSWORD", "test-password", "DB_POOL_SIZE", "2"));

        // When
        var settings = Settings.from(environment);

        // Then
        assertThat(settings.host()).isEqualTo("localhost");
        assertThat(settings.port()).isZero();
        assertThat(settings.poolSize()).isEqualTo(2);
        assertThat(settings.database().jdbcUrl()).endsWith("/test?password=url-secret");
        assertThat(settings.database().user()).isEqualTo("test-user");
        assertThat(settings.database().password()).isEqualTo("test-password");
        assertThat(settings.toString()).doesNotContain("url-secret", "test-password");
    }

    @Test
    void configuresMailWithAStablePublicOrigin() {
        // Given
        var environment = new Environment(Map.of(
                "APP_URL", "https://tasks.example.test/", "SMTP_HOST", "relay.example.test",
                "SMTP_PORT", "587", "SMTP_STARTTLS", "true", "SMTP_USERNAME", "mail-user",
                "SMTP_PASSWORD", "mail-secret", "MAIL_FROM", "tasks@example.test"));

        // When
        var mail = Settings.from(environment).mail();

        // Then
        assertThat(mail.origin()).isEqualTo("https://tasks.example.test");
        assertThat(mail.host()).isEqualTo("relay.example.test");
        assertThat(mail.port()).isEqualTo(587);
        assertThat(mail.startTls()).isTrue();
        assertThat(mail.from()).isEqualTo("tasks@example.test");
        assertThat(mail.toString()).doesNotContain("mail-secret");
    }

    @ParameterizedTest
    @CsvSource({
            "HTTP_PORT, secret-port",
            "HTTP_PORT, 65536",
            "HTTP_HOST, ''",
            "DB_URL, https://localhost?password=url-secret",
            "DB_URL, jdbc:postgresql://localhost?password=url-secret",
            "DB_URL, jdbc:postgresql://localhost:secret-port/tasks",
            "DB_USER, ''",
            "DB_POOL_SIZE, 0",
            "APP_URL, https://example.test/path",
            "SMTP_STARTTLS, maybe"
    })
    void reportsInvalidSettingsByName(String name, String value) {
        // Given
        var environment = new Environment(Map.of(name, value));

        // When
        var failure = catchThrowable(() -> Settings.from(environment));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid environment variable " + name).hasNoCause();
    }
}
