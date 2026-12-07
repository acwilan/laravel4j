package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class EncrypterTest {
    @ParameterizedTest
    @ValueSource(strings = {"", "café ☕"})
    void roundTripsText(String value) {
        // Given
        var encrypter = withKey(key());
        String token = encrypter.encrypt(value);

        // When
        String restored = encrypter.decrypt(token);

        // Then
        assertThat(restored).isEqualTo(value);
    }

    @Test
    void usesAFreshNonceForEveryEncryption() {
        // Given
        var encrypter = withKey(key());
        String first = encrypter.encrypt("same text");

        // When
        String second = encrypter.encrypt("same text");

        // Then
        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void rejectsTamperedCiphertext() {
        // Given
        var encrypter = withKey(key());
        String token = encrypter.encrypt("private");
        byte[] payload = Base64.getUrlDecoder().decode(token.substring(3));
        payload[payload.length - 1] ^= 1;
        String altered = "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload);

        // When
        var failure = catchThrowable(() -> encrypter.decrypt(altered));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid ciphertext");
    }

    @Test
    void readsHistoricalValuesAndWritesWithTheActiveKey() {
        // Given
        String oldKey = key();
        String activeKey = key();
        String historical = withKey(oldKey).encrypt("stored value");
        var rotated = Encrypter.from(new Environment(Map.of(
                "APP_KEY", activeKey, "APP_PREVIOUS_KEYS", key() + "," + oldKey)));

        // When
        String updated = rotated.encrypt(rotated.decrypt(historical));

        // Then
        assertThat(withKey(activeKey).decrypt(updated)).isEqualTo("stored value");
        assertThat(catchThrowable(() -> withKey(oldKey).decrypt(updated))).hasMessage("Invalid ciphertext");
    }

    @ParameterizedTest
    @ValueSource(strings = {"APP_KEY", "APP_PREVIOUS_KEYS"})
    void identifiesMalformedKeySettingsWithoutDisclosingValues(String setting) {
        // Given
        var settings = new java.util.HashMap<>(Map.of("APP_KEY", key()));
        settings.put(setting, "secret!input");

        // When
        var failure = catchThrowable(() -> Encrypter.from(new Environment(settings)));

        // Then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid environment variable " + setting).hasNoCause();
    }

    @Test
    void rejectsAKeyOfTheWrongLength() {
        // Given
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

        // When
        var failure = catchThrowable(() -> withKey(shortKey));

        // Then
        assertThat(failure).hasMessage("Invalid environment variable APP_KEY").hasNoCause();
    }

    private static Encrypter withKey(String key) {
        return Encrypter.from(new Environment(Map.of("APP_KEY", key)));
    }

    private static String key() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
