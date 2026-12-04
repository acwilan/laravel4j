package io.github.acwilan.laravel4j.core;

import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

public final class Request {
    private static final int MAX_JSON_BYTES = 1024 * 1024;
    private final HttpServletRequest servletRequest;
    private final Map<String, String> pathParameters;

    Request(HttpServletRequest servletRequest, Map<String, String> pathParameters) {
        this.servletRequest = servletRequest;
        this.pathParameters = pathParameters;
    }

    public String method() {
        return servletRequest.getMethod();
    }

    public String path() {
        return Objects.requireNonNullElse(servletRequest.getPathInfo(), "/");
    }

    public String url() {
        String query = servletRequest.getQueryString();
        return query == null ? servletRequest.getRequestURI() : servletRequest.getRequestURI() + "?" + query;
    }

    public Optional<String> header(String name) {
        return Optional.ofNullable(servletRequest.getHeader(name));
    }

    public String pathParam(String name) {
        return Objects.requireNonNull(pathParameters.get(name), () -> "Unknown path parameter: " + name);
    }

    /** Parses a path parameter. A null result or a parser runtime exception produces HTTP 400. */
    public <T> T pathParam(String name, Function<String, T> parser) {
        Objects.requireNonNull(parser, "parser");
        String value = pathParam(name);
        try {
            return Objects.requireNonNull(parser.apply(value));
        } catch (RuntimeException ignored) {
            throw new HttpException(400, "Invalid path parameter: " + name);
        }
    }

    public Session session() {
        return new Session(servletRequest.getSession());
    }

    public Optional<Session> existingSession() {
        return Optional.ofNullable(servletRequest.getSession(false)).map(Session::new);
    }

    public <T> T json(Class<T> type) {
        String contentType = servletRequest.getContentType();
        if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            throw new HttpException(415, "Expected application/json");
        }
        if (servletRequest.getContentLengthLong() > MAX_JSON_BYTES) {
            throw new HttpException(413, "Request body is too large");
        }

        try {
            byte[] body = servletRequest.getInputStream().readNBytes(MAX_JSON_BYTES + 1);
            if (body.length > MAX_JSON_BYTES) {
                throw new HttpException(413, "Request body is too large");
            }
            T value = Json.read(body, type);
            if (value == null) {
                throw new HttpException(400, "Expected a JSON value");
            }
            return value;
        } catch (IOException exception) {
            throw new HttpException(400, "Malformed JSON request body");
        }
    }
}
