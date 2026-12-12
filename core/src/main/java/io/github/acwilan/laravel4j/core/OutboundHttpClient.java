package io.github.acwilan.laravel4j.core;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends outbound HTTP requests with configurable per-attempt deadlines and retries.
 * Requests resolve relative targets against a fixed base URI. The built-in transport
 * uses no redirects and buffers the full response body. Close a real client when
 * finished to release its transport resources. Concurrent calls through a fake
 * require a thread-safe {@link Exchange}.
 */
public final class OutboundHttpClient implements AutoCloseable {
    private final URI baseUri;
    private final Duration timeout;
    private final Map<String, String> headers;
    private final int maxAttempts;
    private final Duration retryDelay;
    private final Exchange exchange;
    private final Runnable closeTransport;

    private OutboundHttpClient(Builder builder, Exchange exchange, Runnable closeTransport) {
        baseUri = builder.baseUri;
        timeout = builder.timeout;
        headers = Map.copyOf(builder.headers);
        maxAttempts = builder.maxAttempts;
        retryDelay = builder.retryDelay;
        this.exchange = exchange;
        this.closeTransport = closeTransport;
    }

    /**
     * Creates a builder with a 10-second connection timeout, a 30-second request timeout, and one attempt.
     *
     * @param baseUri the absolute HTTP(S) base URI, treated as a directory
     * @return a builder for the base URI
     * @throws IllegalArgumentException if the URI is invalid or contains user info, a query, or a fragment
     */
    public static Builder builder(URI baseUri) {
        return new Builder(baseUri);
    }

    /**
     * Sends a GET request using the configured retry policy.
     *
     * @param target the relative URI reference to resolve against the base URI
     * @return the response, including HTTP error statuses
     * @throws IllegalArgumentException if the target is invalid
     * @throws IOException if the exchange fails with an I/O error
     * @throws InterruptedException if the caller is interrupted during the exchange or retry delay
     */
    public Response get(String target) throws IOException, InterruptedException {
        return send(Method.GET, target);
    }

    /**
     * Sends a bodyless request. Only idempotent methods are eligible for retries.
     *
     * @param method the request method
     * @param target the relative URI reference to resolve against the base URI
     * @return the response, including HTTP error statuses
     * @throws IllegalArgumentException if the target is invalid
     * @throws IOException if the exchange fails with an I/O error
     * @throws InterruptedException if the caller is interrupted during the exchange or retry delay
     */
    public Response send(Method method, String target) throws IOException, InterruptedException {
        return send(method, target, RetryMode.IDEMPOTENT_ONLY);
    }

    /**
     * Sends a bodyless request with explicit retry eligibility.
     *
     * @param method the request method
     * @param target the relative URI reference to resolve against the base URI
     * @param retryMode which methods may be replayed
     * @return the response, including HTTP error statuses
     * @throws IllegalArgumentException if the target is invalid
     * @throws IOException if the exchange fails with an I/O error
     * @throws InterruptedException if the caller is interrupted during the exchange or retry delay
     */
    public Response send(Method method, String target, RetryMode retryMode) throws IOException, InterruptedException {
        return send(method, target, HttpRequest.BodyPublishers.noBody(), false, retryMode);
    }

    /**
     * Sends a JSON request. Only idempotent methods are eligible for retries.
     *
     * @param method the request method
     * @param target the relative URI reference to resolve against the base URI
     * @param value the value to encode as JSON
     * @return the response, including HTTP error statuses
     * @throws IllegalArgumentException if the target is invalid or the value cannot be serialized
     * @throws IOException if the exchange fails with an I/O error
     * @throws InterruptedException if the caller is interrupted during the exchange or retry delay
     */
    public Response sendJson(Method method, String target, Object value) throws IOException, InterruptedException {
        return sendJson(method, target, value, RetryMode.IDEMPOTENT_ONLY);
    }

    /**
     * Sends a UTF-8 JSON request with explicit retry eligibility and an application/json content type.
     *
     * @param method the request method
     * @param target the relative URI reference to resolve against the base URI
     * @param value the value to encode as JSON
     * @param retryMode which methods may be replayed
     * @return the response, including HTTP error statuses
     * @throws IllegalArgumentException if the target is invalid or the value cannot be serialized
     * @throws IOException if the exchange fails with an I/O error
     * @throws InterruptedException if the caller is interrupted during the exchange or retry delay
     */
    public Response sendJson(Method method, String target, Object value, RetryMode retryMode)
            throws IOException, InterruptedException {
        var body = HttpRequest.BodyPublishers.ofString(Json.write(value));
        return send(method, target, body, true, retryMode);
    }

    /** Closes the owned HTTP transport. A fake client leaves its supplied exchange untouched. */
    @Override
    public void close() {
        closeTransport.run();
    }

    private Response send(Method method, String target, HttpRequest.BodyPublisher body, boolean json,
                          RetryMode retryMode) throws IOException, InterruptedException {
        var reference = URI.create(target);
        if (reference.isAbsolute() || reference.getRawAuthority() != null || reference.getRawFragment() != null) {
            throw new IllegalArgumentException("HTTP target must be a relative URI without a fragment");
        }
        var request = HttpRequest.newBuilder(baseUri.resolve(reference))
                .timeout(timeout)
                .method(method.name(), body);
        headers.forEach(request::setHeader);
        if (json) {
            request.setHeader("Content-Type", "application/json");
        }

        var builtRequest = request.build();
        Objects.requireNonNull(retryMode);
        int attempts = method.idempotent || retryMode == RetryMode.ALLOW_NON_IDEMPOTENT ? maxAttempts : 1;
        for (int remaining = attempts; ; remaining--) {
            try {
                var response = exchange.send(builtRequest);
                if (remaining == 1 || !retryable(response)) {
                    return response;
                }
            } catch (ConnectException | HttpTimeoutException exception) {
                if (remaining == 1) {
                    throw exception;
                }
            }
            Thread.sleep(retryDelay);
        }
    }

    private static Response exchange(HttpClient client, HttpRequest request, long timeoutNanos)
            throws IOException, InterruptedException {
        // Bound the full exchange, including the body after the JDK receives response headers.
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            var response = pending.get(timeoutNanos, TimeUnit.NANOSECONDS);
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException exception) {
            pending.cancel(true);
            throw new HttpTimeoutException("Outbound HTTP request timed out");
        } catch (InterruptedException exception) {
            pending.cancel(true);
            throw exception;
        } catch (ExecutionException exception) {
            switch (exception.getCause()) {
                case IOException cause -> throw cause;
                case RuntimeException cause -> throw cause;
                case Error cause -> throw cause;
                default -> throw new IOException("Outbound HTTP request failed", exception.getCause());
            }
        }
    }

    private static boolean retryable(Response response) {
        return switch (response.status()) {
            case 502, 503, 504 -> response.header("Retry-After").isEmpty();
            default -> false;
        };
    }

    private static Duration positive(Duration duration) {
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("Timeout must be positive");
        }
        return duration;
    }

    /** HTTP methods supported by the outbound client. */
    public enum Method {
        /** Requests a representation. */
        GET(true),
        /** Requests headers without a response body. */
        HEAD(true),
        /** Requests deletion of a resource. */
        DELETE(true),
        /** Replaces a resource representation. */
        PUT(true),
        /** Submits a representation for processing. */
        POST(false),
        /** Applies a partial update to a resource. */
        PATCH(false);

        private final boolean idempotent;

        Method(boolean idempotent) {
            this.idempotent = idempotent;
        }
    }

    /** Controls which methods may be retried. */
    public enum RetryMode {
        /** Retries only idempotent methods. */
        IDEMPOTENT_ONLY,
        /** Allows retries for non-idempotent methods as well. */
        ALLOW_NON_IDEMPOTENT
    }

    /** Executes one attempt. A substitute supplied through {@link Builder#fake(Exchange)} is responsible for enforcing any deadline. */
    @FunctionalInterface
    public interface Exchange {
        /**
         * Executes one request, returning HTTP errors as responses.
         *
         * @param request the fully configured request for this attempt
         * @return the HTTP response
         * @throws IOException if the exchange fails with an I/O error
         * @throws InterruptedException if the exchange is interrupted
         */
        Response send(HttpRequest request) throws IOException, InterruptedException;
    }

    /** Configures and constructs an outbound client. Builders are mutable and intended for use by one thread at a time. */
    public static final class Builder {
        private final URI baseUri;
        private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration timeout = Duration.ofSeconds(30);
        private int maxAttempts = 1;
        private Duration retryDelay = Duration.ZERO;

        private Builder(URI baseUri) {
            HttpRequest.newBuilder(baseUri);
            if (baseUri.getRawUserInfo() != null || baseUri.getRawQuery() != null || baseUri.getRawFragment() != null) {
                throw new IllegalArgumentException("HTTP base URI must not contain user info, a query, or a fragment");
            }
            this.baseUri = baseUri.getRawPath().endsWith("/") ? baseUri : URI.create(baseUri + "/");
        }

        /**
         * Sets a default request header, replacing any previous value for the name case-insensitively.
         *
         * @param name the header name
         * @param value the header value
         * @return this builder
         * @throws IllegalArgumentException if the header is invalid or restricted by the JDK
         */
        public Builder header(String name, String value) {
            HttpRequest.newBuilder(baseUri).setHeader(name, value);
            headers.put(name, value);
            return this;
        }

        /**
         * Sets the timeout for establishing new connections.
         *
         * @param value the positive connection timeout
         * @return this builder
         * @throws IllegalArgumentException if the timeout is nonpositive
         */
        public Builder connectTimeout(Duration value) {
            connectTimeout = positive(value);
            return this;
        }

        /**
         * Sets the timeout for each attempt, including reading the response body with the real transport.
         *
         * @param value the positive per-attempt timeout
         * @return this builder
         * @throws IllegalArgumentException if the timeout is nonpositive
         */
        public Builder timeout(Duration value) {
            timeout = positive(value);
            return this;
        }

        /**
         * Configures retries for eligible requests. Connection failures reported as
         * {@link ConnectException}, {@link HttpTimeoutException timeouts}, and HTTP 502,
         * 503, or 504 responses without a {@code Retry-After} header can be retried.
         * Each attempt receives its own timeout.
         *
         * @param attempts the maximum attempts, including the first
         * @param delay the fixed delay between attempts
         * @return this builder
         * @throws IllegalArgumentException if attempts is less than one or the delay is negative
         */
        public Builder retry(int attempts, Duration delay) {
            if (attempts < 1 || delay.isNegative()) {
                throw new IllegalArgumentException("Retry requires at least one attempt and a nonnegative delay");
            }
            maxAttempts = attempts;
            retryDelay = delay;
            return this;
        }

        /**
         * Creates a client with a new owned JDK HTTP transport.
         *
         * @return the configured client, which the caller should close when finished
         */
        public OutboundHttpClient build() {
            var client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
            long timeoutNanos = TimeUnit.NANOSECONDS.convert(timeout);
            return new OutboundHttpClient(this, request -> exchange(client, request, timeoutNanos), client::close);
        }

        /**
         * Creates a client that bypasses the JDK transport and retains the configured retry policy.
         * Closing the client does not close the exchange.
         *
         * @param substitute the exchange to invoke for each attempt
         * @return the configured fake client
         */
        public OutboundHttpClient fake(Exchange substitute) {
            return new OutboundHttpClient(this, Objects.requireNonNull(substitute), () -> {});
        }
    }

    /** An immutable outbound response with a status, headers, and defensively copied body bytes. */
    public static final class Response {
        private final int status;
        private final HttpHeaders headers;
        private final byte[] body;

        /**
         * Creates a response and copies its body bytes.
         *
         * @param status the HTTP status code
         * @param headers the response headers
         * @param body the bytes to copy
         */
        public Response(int status, HttpHeaders headers, byte[] body) {
            this.status = status;
            this.headers = Objects.requireNonNull(headers);
            this.body = body.clone();
        }

        /**
         * Creates a response with a UTF-8 JSON body and an application/json content type.
         *
         * @param status the HTTP status code
         * @param value the value to serialize
         * @return the JSON response
         * @throws IllegalArgumentException if serialization fails
         */
        public static Response json(int status, Object value) {
            var headers = HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (k, v) -> true);
            return new Response(status, headers, Json.write(value).getBytes(StandardCharsets.UTF_8));
        }

        /**
         * Returns the HTTP status.
         *
         * @return the status code
         */
        public int status() {
            return status;
        }

        /**
         * Returns the response headers.
         *
         * @return the immutable headers
         */
        public HttpHeaders headers() {
            return headers;
        }

        /**
         * Looks up a header case-insensitively.
         *
         * @param name the header name
         * @return the first value, or empty if absent
         */
        public Optional<String> header(String name) {
            return headers.firstValue(name);
        }

        /**
         * Copies the response body.
         *
         * @return a new byte array containing the body
         */
        public byte[] bytes() {
            return body.clone();
        }

        /**
         * Decodes the response body.
         *
         * @return the body as UTF-8 text
         */
        public String body() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /**
         * Decodes the response body as JSON regardless of status.
         *
         * @param <T> the decoded type
         * @param type the class to deserialize into
         * @return the decoded body
         * @throws IOException if the body cannot be read as the requested type
         */
        public <T> T json(Class<T> type) throws IOException {
            return Json.read(body, type);
        }

        /**
         * Checks the status code.
         *
         * @return whether the status is in the 2xx range
         */
        public boolean successful() {
            return status >= 200 && status < 300;
        }

        /**
         * Checks for a client or server HTTP error.
         *
         * @return this response if the status is outside the 4xx and 5xx ranges
         * @throws StatusException if the status is in the 4xx or 5xx range
         */
        public Response throwIfFailed() throws StatusException {
            if (status >= 400 && status < 600) {
                throw new StatusException(this);
            }
            return this;
        }
    }

    /** A failure reported by {@link Response#throwIfFailed()} for a 4xx or 5xx response. */
    public static final class StatusException extends IOException {
        private final Response response;

        private StatusException(Response response) {
            super("Outbound HTTP request returned " + response.status());
            this.response = response;
        }

        /**
         * Retrieves the response associated with the exception.
         *
         * @return the original HTTP response
         */
        public Response response() {
            return response;
        }
    }
}
