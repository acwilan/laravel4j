package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

final class PasswordHasherTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void checksTheSuppliedPassword(boolean matches) {
        // Given
        String hash = PasswordHasher.hash("contraseña".toCharArray());
        char[] candidate = (matches ? "contraseña" : "contrasena").toCharArray();

        // When
        boolean verified = PasswordHasher.verify(candidate, hash);

        // Then
        assertThat(verified).isEqualTo(matches);
    }

    @Test
    void saltsEachHashIndependently() {
        // Given
        char[] password = "same password".toCharArray();
        String first = PasswordHasher.hash(password);

        // When
        String second = PasswordHasher.hash(password);

        // Then
        assertThat(second).isNotEqualTo(first);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "other", "pbkdf2-sha256$600000$!", "pbkdf2-sha256$600000$!$!", "pbkdf2-sha256$600000$$"})
    void rejectsMalformedStoredHashes(String hash) {
        // Given
        char[] password = "candidate".toCharArray();

        // When
        boolean verified = PasswordHasher.verify(password, hash);

        // Then
        assertThat(verified).isFalse();
    }
}
