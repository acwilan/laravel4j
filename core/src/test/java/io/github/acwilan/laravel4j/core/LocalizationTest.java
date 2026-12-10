package io.github.acwilan.laravel4j.core;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

class LocalizationTest {
    private static final Locale RUSSIAN = Locale.forLanguageTag("ru-RU");
    private final Localization localization = new Localization("localization.messages",
            getClass().getClassLoader(), Locale.ENGLISH, List.of(RUSSIAN));

    @Test
    void usesTheConfiguredFallbackAndReturnsMissingKeys() {
        // Given
        Map<String, Integer> count = Map.of("count", 2);

        // When
        var translations = List.of(localization.translate("fruit", count),
                localization.translate("rootOnly", Map.of()), localization.translate("unknown", Map.of()));

        // Then
        assertThat(translations).containsExactly("2 apples", "Root entry", "unknown");
    }

    @Test
    void isolatesConcurrentLocalesAndFormatsRegionalAndParentCatalogEntries() throws Exception {
        // Given
        var router = new Router();
        var entered = new CountDownLatch(2);
        router.group("/", localization.middleware(), routes -> routes.get("/", request -> {
            entered.countDown();
            if (!entered.await(10, SECONDS)) {
                throw new IllegalStateException("Both requests must enter the handler");
            }
            return Response.text(200, Localization.locale().toLanguageTag() + " | "
                    + localization.translate("greeting", Map.of()) + " | "
                    + localization.translate("fruit", Map.of("count", 1)) + " | "
                    + localization.translate("fruit", Map.of("count", 2)) + " | "
                    + localization.translate("fruit", Map.of("count", 5)) + " | "
                    + localization.translate("rootOnly", Map.of()) + " | "
                    + localization.translate("fallbackFruit", Map.of("count", 21)));
        }));
        try (var app = Application.start("127.0.0.1", 0, router); var client = HttpClient.newHttpClient()) {
            // When
            var russian = client.sendAsync(request(app, "/", "en;q=0.2,ru-RU;q=0.9"),
                    HttpResponse.BodyHandlers.ofString());
            var english = client.sendAsync(request(app, "/", "fr"),
                    HttpResponse.BodyHandlers.ofString());

            // Then
            assertThat(russian.get(15, SECONDS).body())
                    .isEqualTo("ru-RU | Привет | 1 яблоко | 2 яблока | 5 яблок | Root entry | 21 apples");
            assertThat(english.get(15, SECONDS).body())
                    .isEqualTo("en | greeting | 1 apple | 2 apples | 5 apples | Root entry | 21 apples");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void passesTheResolvedLocaleToValidation(boolean json) throws Exception {
        // Given
        try (var validation = new Validation()) {
            var router = new Router();
            router.group("/", localization.middleware(request -> RUSSIAN), routes ->
                    routes.get("/", request -> Response.json(200, json
                            ? validation.validate(new Input("", ""))
                            : validation.errors(new Input("", "")))));
            try (var app = Application.start("127.0.0.1", 0, router); var client = HttpClient.newHttpClient()) {
                // When
                var response = client.send(request(app, "/", "en"), HttpResponse.BodyHandlers.ofString());

                // Then
                assertThat(response.statusCode()).isEqualTo(json ? 422 : 200);
                assertThat(response.body()).contains("В заголовке должно быть не меньше 3 символов.",
                        "не должно быть пустым");
                if (json) {
                    assertThat(response.body()).contains("Проверьте введённые данные.");
                }
            }
        }
    }

    private static HttpRequest request(Application app, String path, String language) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + path))
                .header("Accept-Language", language)
                .build();
    }

    private record Input(@Size(min = 3, message = "{title.size}") String title,
                         @NotBlank String description) {
    }
}
