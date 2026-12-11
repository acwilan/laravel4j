package io.github.acwilan.laravel4j.core;

import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class EcosystemIntegrationExamplesTest {
    @ParameterizedTest
    @CsvSource({
            "https://buy.stripe.com/test_example,buy.stripe.com",
            "https://billing.example.test/pay?_ptxn=txn_example,billing.example.test"
    })
    void redirectsToTheProvidersCheckout(String url, String host) {
        // Given
        var checkoutUrl = URI.create(url);

        // When
        var response = redirectToCheckout(checkoutUrl, host);

        // Then
        assertThat(response.status()).isEqualTo(303);
        assertThat(response.headers()).containsEntry("Location", url);
    }

    @ParameterizedTest
    @CsvSource({"http://buy.stripe.com/test", "//buy.stripe.com/test", "https://buy.stripe.com.evil.test/",
            "https://user@buy.stripe.com/test", "https://buy.stripe.com:444/test"})
    void rejectsCheckoutUrlsOutsideTheConfiguredOrigin(String url) {
        // Given
        var checkoutUrl = URI.create(url);

        // When / Then
        assertThatThrownBy(() -> redirectToCheckout(checkoutUrl, "buy.stripe.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"pilot,true", "control,false", "unknown,false"})
    void evaluatesAFlagForTheAuthenticatedAccount(String accountId, boolean expected) {
        // Given
        var rollout = Map.of("pilot", true, "control", false);

        // When
        boolean enabled = newReportsEnabled(rollout, accountId);

        // Then
        assertThat(enabled).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"204,false", "500,true"})
    void recordsTheHandlerOutcome(int status, boolean throwsException, @TempDir Path directory) throws Exception {
        // Given
        var failure = new IllegalStateException("example failure");
        Supplier<Response> handler = () -> {
            if (throwsException) {
                throw failure;
            }
            return Response.empty(status);
        };
        var file = directory.resolve("request.jfr");

        try (var recording = new Recording()) {
            recording.enable(RequestOutcome.class);
            recording.start();

            // When / Then
            if (throwsException) {
                assertThatThrownBy(() -> observe("GET /reports", handler)).isSameAs(failure);
            } else {
                assertThat(observe("GET /reports", handler).status()).isEqualTo(status);
            }
            recording.stop();
            recording.dump(file);
        }

        assertThat(RecordingFile.readAllEvents(file)).singleElement().satisfies(event -> {
            assertThat(event.getString("route")).isEqualTo("GET /reports");
            assertThat(event.getInt("status")).isEqualTo(status);
        });
    }

    private static Response redirectToCheckout(URI checkout, String allowedHost) {
        if (!"https".equalsIgnoreCase(checkout.getScheme())
                || !allowedHost.equalsIgnoreCase(checkout.getHost())
                || checkout.getRawUserInfo() != null
                || (checkout.getPort() != -1 && checkout.getPort() != 443)) {
            throw new IllegalArgumentException("Unexpected checkout origin");
        }
        return Response.redirect(checkout.toASCIIString());
    }

    private static boolean newReportsEnabled(Map<String, Boolean> rollout, String accountId) {
        return rollout.getOrDefault(accountId, false);
    }

    private static Response observe(String route, Supplier<Response> handler) {
        var event = new RequestOutcome();
        event.route = route;
        event.status = 500;
        event.begin();
        try {
            var response = handler.get();
            event.status = response.status();
            return response;
        } finally {
            event.commit();
        }
    }

    @Name("example.RequestOutcome")
    static final class RequestOutcome extends Event {
        String route;
        int status;
    }
}
