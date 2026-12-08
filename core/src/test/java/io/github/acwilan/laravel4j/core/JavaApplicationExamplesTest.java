package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

final class JavaApplicationExamplesTest {
    @Test
    void stripsFiltersAndDeduplicatesLabelsInEncounterOrder() {
        // Given
        var labels = List.of(" Café ", " ", "Inbox", "Café");

        // When
        var cleaned = labels.stream()
                .map(String::strip)
                .filter(label -> !label.isEmpty())
                .distinct()
                .toList();

        // Then
        assertThat(cleaned).containsExactly("Café", "Inbox");
    }

    @ParameterizedTest
    @CsvSource({"und, inbox", "tr, ınbox"})
    void lowercasesUsingTheRequestedLocale(String languageTag, String expected) {
        // Given
        var locale = Locale.forLanguageTag(languageTag);

        // When
        var result = "INBOX".toLowerCase(locale);

        // Then
        assertThat(result).isEqualTo(expected);
    }
}
