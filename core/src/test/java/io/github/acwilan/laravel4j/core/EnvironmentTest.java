package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class EnvironmentTest {
    @Test
    void convertsAnOverrideToTheRequestedType() {
        // Given
        var environment = new Environment(Map.of("APP_PORT", "9000"));

        // When
        int port = environment.getOrDefault("APP_PORT", "8080", Integer::parseInt);

        // Then
        assertThat(port).isEqualTo(9000);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void identifiesAMissingRequiredValue(String value) {
        // Given
        var environment = new Environment(value == null ? Map.of() : Map.of("APP_TOKEN", value));

        // When
        var failure = catchThrowable(() -> environment.required("APP_TOKEN", Function.identity()));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing environment variable APP_TOKEN").hasNoCause();
    }

    @Test
    void redactsParserDiagnostics() {
        // Given
        var environment = new Environment(Map.of("APP_TOKEN", "secret-input"));

        // When
        var failure = catchThrowable(() -> environment.required("APP_TOKEN", Integer::parseInt));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid environment variable APP_TOKEN").hasNoCause();
    }
}
