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

    @ParameterizedTest
    @CsvSource({
            "HTTP_PORT, secret-port",
            "HTTP_PORT, 65536",
            "HTTP_HOST, ''",
            "DB_URL, https://localhost?password=url-secret",
            "DB_URL, jdbc:postgresql://localhost?password=url-secret",
            "DB_URL, jdbc:postgresql://localhost:secret-port/tasks",
            "DB_USER, ''",
            "DB_POOL_SIZE, 0"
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
