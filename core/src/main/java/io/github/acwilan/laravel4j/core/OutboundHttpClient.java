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

/** Sends outbound HTTP requests with configurable deadlines and retries. */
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

    /** Creates a builder for an outbound client. */
    public static Builder builder(URI baseUri) {
        return new Builder(baseUri);
    }

    /** Sends a GET request. */
    public Response get(String target) throws IOException, InterruptedException {
        return send(Method.GET, target);
    }

    /** Sends an HTTP request with a byte-array body. */
    public Response send(Method method, String target) throws IOException, InterruptedException {
        return send(method, target, RetryMode.IDEMPOTENT_ONLY);
    }

    /** Sends an HTTP request with headers and a byte-array body. */
    public Response send(Method method, String target, RetryMode retryMode) throws IOException, InterruptedException {
        return send(method, target, HttpRequest.BodyPublishers.noBody(), false, retryMode);
    }

    /** Sends an HTTP request with a JSON body. */
    public Response sendJson(Method method, String target, Object value) throws IOException, InterruptedException {
        return sendJson(method, target, value, RetryMode.IDEMPOTENT_ONLY);
    }

    /** Sends an HTTP request with headers and a JSON body. */
    public Response sendJson(Method method, String target, Object value, RetryMode retryMode)
            throws IOException, InterruptedException {
        var body = HttpRequest.BodyPublishers.ofString(Json.write(value));
        return send(method, target, body, true, retryMode);
    }

    /** Closes the outbound client. */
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

    /** Executes a single outbound request. */
    @FunctionalInterface
    public interface Exchange {
        /** Sends the request and returns its HTTP response. */
        Response send(HttpRequest request) throws IOException, InterruptedException;
    }

    /** Configures and constructs an outbound client. */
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

        /** Sets a default request header. */
        public Builder header(String name, String value) {
            HttpRequest.newBuilder(baseUri).setHeader(name, value);
            headers.put(name, value);
            return this;
        }

        /** Sets the connection-establishment timeout. */
        public Builder connectTimeout(Duration value) {
            connectTimeout = positive(value);
            return this;
        }

        /** Sets the request timeout. */
        public Builder timeout(Duration value) {
            timeout = positive(value);
            return this;
        }

        /** Configures retry behavior. */
        public Builder retry(int attempts, Duration delay) {
            if (attempts < 1 || delay.isNegative()) {
                throw new IllegalArgumentException("Retry requires at least one attempt and a nonnegative delay");
            }
            maxAttempts = attempts;
            retryDelay = delay;
            return this;
        }

        /** Creates the configured HTTP client. */
        public OutboundHttpClient build() {
            var client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
            long timeoutNanos = TimeUnit.NANOSECONDS.convert(timeout);
            return new OutboundHttpClient(this, request -> exchange(client, request, timeoutNanos), client::close);
        }

        /** Creates a client backed by a supplied request exchange. */
        public OutboundHttpClient fake(Exchange substitute) {
            return new OutboundHttpClient(this, Objects.requireNonNull(substitute), () -> {});
        }
    }

    /** The status, headers and body of an outbound HTTP response. */
    public static final class Response {
        private final int status;
        private final HttpHeaders headers;
        private final byte[] body;

        /** Creates a response from status, headers and bytes. */
        public Response(int status, HttpHeaders headers, byte[] body) {
            this.status = status;
            this.headers = Objects.requireNonNull(headers);
            this.body = body.clone();
        }

        /** Creates a response with a JSON-encoded body. */
        public static Response json(int status, Object value) {
            var headers = HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (k, v) -> true);
            return new Response(status, headers, Json.write(value).getBytes(StandardCharsets.UTF_8));
        }

        /** Returns the HTTP response status. */
        public int status() {
            return status;
        }

        /** Returns the response headers. */
        public HttpHeaders headers() {
            return headers;
        }

        /** Looks up the response header by name. */
        public Optional<String> header(String name) {
            return headers.firstValue(name);
        }

        /** Returns the response body as bytes. */
        public byte[] bytes() {
            return body.clone();
        }

        /** Decodes the response body as text. */
        public String body() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /** Decodes the response body as the requested JSON type. */
        public <T> T json(Class<T> type) throws IOException {
            return Json.read(body, type);
        }

        /** Reports whether the status is in the 2xx range. */
        public boolean successful() {
            return status >= 200 && status < 300;
        }

        /** Throws a status exception for a non-successful response. */
        public Response throwIfFailed() throws StatusException {
            if (status >= 400 && status < 600) {
                throw new StatusException(this);
            }
            return this;
        }
    }

    /** A failure caused by a non-successful HTTP status. */
    public static final class StatusException extends IOException {
        private final Response response;

        private StatusException(Response response) {
            super("Outbound HTTP request returned " + response.status());
            this.response = response;
        }

        /** Returns the response that caused the failure. */
        public Response response() {
            return response;
        }
    }
}
