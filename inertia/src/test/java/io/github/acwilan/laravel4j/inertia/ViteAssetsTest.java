package io.github.acwilan.laravel4j.inertia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

final class ViteAssetsTest {
    @Test
    void resolvesAManifestKeyToThePublicAssetUrl() throws Exception {
        // Given
        var assets = ViteAssets.load(getClass().getClassLoader(), "web", "main.js");

        // When
        String url = assets.url("style.css");

        // Then
        assertThat(url).isEqualTo("/assets/style-abc.css");
    }

    @ParameterizedTest
    @CsvSource({
            "missing.css, Missing Vite manifest entry: missing.css",
            "invalid.css, Invalid asset path in Vite manifest: assets/../invalid.css"
    })
    void rejectsMissingAndInvalidManifestEntries(String source, String message) throws IOException {
        // Given
        var assets = ViteAssets.load(getClass().getClassLoader(), "web", "main.js");

        // When / Then
        assertThatIOException().isThrownBy(() -> assets.url(source)).withMessage(message);
    }
}
