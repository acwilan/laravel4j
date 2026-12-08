package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

final class UnicodeTextTest {
    @ParameterizedTest
    @CsvSource({
            "abc, 2, …, ab…",
            "e\u0301x, 1, …, e\u0301…",
            "👩🏽‍💻x, 1, …, 👩🏽‍💻…",
            "🇬🇹x, 1, '', 🇬🇹",
            "👩🏽‍💻, 1, …, 👩🏽‍💻",
            "a, 5, …, a",
            "'', 0, …, ''",
            "a, 0, …, …"
    })
    void truncatesAtGraphemeBoundaries(String text, int limit, String suffix, String expected) {
        // Given the text, limit, and suffix

        // When
        var result = UnicodeText.truncate(text, limit, suffix);

        // Then
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void rejectsNegativeLimits() {
        // Given
        var text = "abc";

        // When / Then
        assertThatIllegalArgumentException().isThrownBy(() -> UnicodeText.truncate(text, -1, "…"));
    }

    @ParameterizedTest
    @CsvSource({", …", "abc,"})
    void rejectsNullTextOrSuffix(String text, String suffix) {
        // Given the text and suffix

        // When / Then
        assertThatNullPointerException().isThrownBy(() -> UnicodeText.truncate(text, 1, suffix));
    }
}
