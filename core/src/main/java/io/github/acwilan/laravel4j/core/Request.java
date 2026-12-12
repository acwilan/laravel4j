package io.github.acwilan.laravel4j.core;

import jakarta.servlet.http.HttpServletRequest;
import org.eclipse.jetty.util.UrlEncoded;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Provides the HTTP request data available to route handlers. */
public final class Request {
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_QUERY_LENGTH = 8 * 1024;
    private static final int MAX_PARAMETERS = 1_000;
    private final HttpServletRequest servletRequest;
    private final Map<String, String> pathParameters;
    private Map<String, List<String>> query;
    private Map<String, List<String>> form;
    private MultipartForm multipart;

    Request(HttpServletRequest servletRequest, Map<String, String> pathParameters) {
        this.servletRequest = servletRequest;
        this.pathParameters = pathParameters;
    }

    /** Returns the HTTP request method. */
    public String method() {
        return servletRequest.getMethod();
    }

    /** Returns the request path. */
    public String path() {
        return Objects.requireNonNullElse(servletRequest.getPathInfo(), "/");
    }

    /** Returns the request URL. */
    public String url() {
        String query = servletRequest.getQueryString();
        return query == null ? servletRequest.getRequestURI() : servletRequest.getRequestURI() + "?" + query;
    }

    /** Looks up a request header by name. */
    public Optional<String> header(String name) {
        return Optional.ofNullable(servletRequest.getHeader(name));
    }

    /** Returns the value captured by a named route parameter. */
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

    /** Returns a session, creating one if needed. */
    public Session session() {
        return new Session(servletRequest.getSession());
    }

    /** Issues a fresh cookie for the current session while preserving its attributes. */
    public void renewSessionId() {
        servletRequest.getSession();
        servletRequest.changeSessionId();
    }

    /** Looks up the session without creating one. */
    public Optional<Session> existingSession() {
        return Optional.ofNullable(servletRequest.getSession(false)).map(Session::new);
    }

    /** Returns UTF-8 query parameters, preserving repeated values in their original order. */
    public Map<String, List<String>> query() {
        if (query == null) {
            String raw = Objects.requireNonNullElse(servletRequest.getQueryString(), "");
            if (raw.length() > MAX_QUERY_LENGTH) {
                throw new HttpException(414, "Query string is too large");
            }
            query = decodeParameters(raw, 414, "Malformed query string");
        }
        return query;
    }

    /** Returns body fields from a UTF-8 URL-encoded or multipart form. */
    public Map<String, List<String>> form() {
        if (mediaType().equalsIgnoreCase("multipart/form-data")) {
            return multipart().fields();
        }
        requireMediaType("application/x-www-form-urlencoded");
        if (form == null) {
            String malformed = "Malformed form request body";
            try {
                String raw = UTF_8.newDecoder().decode(ByteBuffer.wrap(readBody(MAX_BODY_BYTES))).toString();
                form = decodeParameters(raw, 413, malformed);
            } catch (IOException exception) {
                throw new HttpException(400, malformed);
            }
        }
        return form;
    }

    /** Returns uploaded files from a multipart form, grouped by field name. */
    public Map<String, List<UploadedFile>> files() {
        requireMediaType("multipart/form-data");
        return multipart().files();
    }

    /** Decodes the JSON request body as the requested type. */
    public <T> T json(Class<T> type) {
        requireMediaType("application/json");
        try {
            T value = Json.read(readBody(MAX_BODY_BYTES), type);
            if (value == null) {
                throw new HttpException(400, "Expected a JSON value");
            }
            return value;
        } catch (IOException exception) {
            throw new HttpException(400, "Malformed JSON request body");
        }
    }

    private MultipartForm multipart() {
        if (multipart == null) {
            try {
                multipart = MultipartForm.parse(servletRequest.getContentType(), readBody(MultipartForm.MAX_BODY_BYTES));
            } catch (IOException exception) {
                throw new HttpException(400, "Malformed multipart request body");
            }
        }
        return multipart;
    }

    private String mediaType() {
        return Objects.requireNonNullElse(servletRequest.getContentType(), "").split(";", 2)[0].trim();
    }

    private void requireMediaType(String expected) {
        if (!mediaType().equalsIgnoreCase(expected)) {
            throw new HttpException(415, "Expected " + expected);
        }
    }

    private byte[] readBody(int limit) throws IOException {
        if (servletRequest.getContentLengthLong() > limit) {
            throw new HttpException(413, "Request body is too large");
        }
        byte[] body = servletRequest.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) {
            throw new HttpException(413, "Request body is too large");
        }
        return body;
    }

    private static Map<String, List<String>> decodeParameters(String raw, int limitStatus, String malformed) {
        Map<String, List<String>> values = new LinkedHashMap<>();
        try {
            UrlEncoded.decodeTo(raw, (name, value) -> addValue(values, name, value), UTF_8, MAX_PARAMETERS);
        } catch (IllegalStateException exception) {
            throw new HttpException(limitStatus, "Too many parameters");
        } catch (IllegalArgumentException exception) {
            throw new HttpException(400, malformed);
        }
        return freezeValues(values);
    }

    static <T> void addValue(Map<String, List<T>> values, String name, T value) {
        values.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
    }

    static <T> Map<String, List<T>> freezeValues(Map<String, List<T>> values) {
        values.replaceAll((name, entries) -> List.copyOf(entries));
        return Map.copyOf(values);
    }
}
