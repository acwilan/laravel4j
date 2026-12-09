package io.github.acwilan.laravel4j.core;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.acwilan.laravel4j.core.OutboundHttpClient.Method.POST;
import static io.github.acwilan.laravel4j.core.OutboundHttpClient.RetryMode.ALLOW_NON_IDEMPOTENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

final class OutboundHttpClientTest {
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsConfiguredHeadersAndRoundTripsTypedJson() throws Exception {
        // Given
        server.createContext("/api/messages", exchange -> {
            try (exchange) {
                if (!exchange.getRequestMethod().equals("POST")
                        || !"lang=en%20US".equals(exchange.getRequestURI().getRawQuery())
                        || !"Bearer example".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || !"application/json".equals(exchange.getRequestHeaders().getFirst("Content-Type"))) {
                    reply(exchange, 400, "Unexpected request");
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                reply(exchange, 201, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
        });
        try (var client = client().header("Authorization", "Bearer example").build()) {
            // When
            var response = client.sendJson(POST, "messages?lang=en%20US", new Message("Olá"));

            // Then
            assertThat(response.status()).isEqualTo(201);
            assertThat(response.successful()).isTrue();
            assertThat(response.header("content-type")).contains("application/json");
            assertThat(response.json(Message.class)).isEqualTo(new Message("Olá"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void timesOutWaitingForResponse(boolean sendHeadersFirst) throws Exception {
        // Given
        var release = new CountDownLatch(1);
        var headersSent = new CountDownLatch(1);
        server.createContext("/api/slow", exchange -> {
            try (exchange) {
                if (sendHeadersFirst) {
                    exchange.sendResponseHeaders(200, 2);
                    exchange.getResponseBody().write('a');
                    exchange.getResponseBody().flush();
                    headersSent.countDown();
                }
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                if (sendHeadersFirst) {
                    exchange.getResponseBody().write('b');
                } else {
                    reply(exchange, 200, "ab");
                }
            }
        });
        try (var client = client().timeout(Duration.ofSeconds(1)).build()) {
            // When
            Throwable failure;
            try {
                failure = catchThrowable(() -> client.get("slow"));
            } finally {
                release.countDown();
            }

            // Then
            assertThat(failure).isInstanceOf(HttpTimeoutException.class);
            if (sendHeadersFirst) {
                assertThat(headersSent.getCount()).isZero();
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"502, false, 2", "503, false, 2", "504, false, 2", "503, true, 1",
            "429, false, 1", "400, false, 1", "500, false, 1"})
    void retriesOnlySelectedResponses(int status, boolean retryAfter, int expectedAttempts) throws Exception {
        // Given
        var attempts = new AtomicInteger();
        server.createContext("/api/service", exchange -> {
            try (exchange) {
                if (retryAfter) {
                    exchange.getResponseHeaders().set("Retry-After", "60");
                }
                reply(exchange, attempts.incrementAndGet() == 1 ? status : 200, "service");
            }
        });
        try (var client = client().retry(2, Duration.ZERO).build()) {
            // When
            var response = client.get("service");

            // Then
            assertThat(attempts.get()).isEqualTo(expectedAttempts);
            assertThat(response.status()).isEqualTo(expectedAttempts == 1 ? status : 200);
        }
    }

    @ParameterizedTest
    @CsvSource({"IDEMPOTENT_ONLY, 1", "ALLOW_NON_IDEMPOTENT, 2"})
    void requiresExplicitOptInToReplayPost(OutboundHttpClient.RetryMode mode, int expectedAttempts) throws Exception {
        // Given
        var attempts = new AtomicInteger();
        server.createContext("/api/write", exchange -> {
            try (exchange) {
                var body = Json.read(exchange.getRequestBody().readAllBytes(), Message.class);
                int attempt = attempts.incrementAndGet();
                reply(exchange, attempt == 1 ? 503 : 200, body.text());
            }
        });
        try (var client = client().retry(2, Duration.ZERO).build()) {
            // When
            var response = client.sendJson(POST, "write", new Message("same payload"), mode);

            // Then
            assertThat(attempts.get()).isEqualTo(expectedAttempts);
            assertThat(response.status()).isEqualTo(mode == ALLOW_NON_IDEMPOTENT ? 200 : 503);
            assertThat(response.body()).isEqualTo("same payload");
        }
    }

    @Test
    void reportsAnExhaustedHttpFailureWithItsResponse() throws Exception {
        // Given
        var attempts = new AtomicInteger();
        server.createContext("/api/error", exchange -> {
            try (exchange) {
                reply(exchange, 503, "failure " + attempts.incrementAndGet());
            }
        });
        try (var client = client().retry(2, Duration.ZERO).build()) {
            // When
            var failure = catchThrowableOfType(OutboundHttpClient.StatusException.class,
                    () -> client.get("error").throwIfFailed());

            // Then
            assertThat(failure).hasMessageContaining("503");
            assertThat(failure.response().body()).isEqualTo("failure 2");
        }
    }

    @Test
    void reportsInvalidJsonFromTheServer() throws Exception {
        // Given
        server.createContext("/api/bad-json", exchange -> {
            try (exchange) {
                reply(exchange, 200, "{broken");
            }
        });
        try (var client = client().build()) {
            // When
            var failure = catchThrowable(() -> client.get("bad-json").json(Message.class));

            // Then
            assertThat(failure).isInstanceOf(IOException.class);
        }
    }

    @Test
    void retriesATransportTimeoutUsingTheFake() throws Exception {
        // Given
        var attempts = new AtomicInteger();
        try (var client = client().header("Accept", "application/json").retry(2, Duration.ZERO).fake(request -> {
            assertThat(request.uri().getPath()).isEqualTo("/api/messages");
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.headers().firstValue("Accept")).contains("application/json");
            if (attempts.incrementAndGet() == 1) {
                throw new HttpTimeoutException("timed out");
            }
            return OutboundHttpClient.Response.json(200, new Message("stubbed"));
        })) {
            // When
            var result = client.get("messages").json(Message.class);

            // Then
            assertThat(result).isEqualTo(new Message("stubbed"));
            assertThat(attempts.get()).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://other.example/messages", "//other.example/messages", "messages#fragment"})
    void rejectsTargetsThatAreNotRelativeHttpReferences(String target) {
        // Given
        try (var client = client().fake(request -> {
            throw new AssertionError("Unexpected request");
        })) {
            // When
            var failure = catchThrowable(() -> client.get(target));

            // Then
            assertThat(failure).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private OutboundHttpClient.Builder client() {
        return OutboundHttpClient.builder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api"));
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private record Message(String text) {}
}
