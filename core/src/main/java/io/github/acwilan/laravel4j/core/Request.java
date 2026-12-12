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

/**
 * Provides request data for the matched route. Use this servlet-backed object
 * only during request handling. Query parameters and body fields are read
 * separately. Form and multipart results are cached within the request, while
 * {@link #json(Class)} consumes the body stream on each call.
 */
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

    /**
     * Returns the incoming HTTP method, including HEAD when routed to a GET handler.
     *
     * @return the HTTP method
     */
    public String method() {
        return servletRequest.getMethod();
    }

    /**
     * Returns the path used for route matching.
     *
     * @return the servlet path info, or {@code /} when absent
     */
    public String path() {
        return Objects.requireNonNullElse(servletRequest.getPathInfo(), "/");
    }

    /**
     * Returns the request URI with its original query string, if present.
     *
     * @return the origin-relative URI without a scheme or authority
     */
    public String url() {
        String query = servletRequest.getQueryString();
        return query == null ? servletRequest.getRequestURI() : servletRequest.getRequestURI() + "?" + query;
    }

    /**
     * Looks up the first value of a request header.
     *
     * @param name the case-insensitive header name
     * @return the value, or an empty optional if the header is absent
     */
    public Optional<String> header(String name) {
        return Optional.ofNullable(servletRequest.getHeader(name));
    }

    /**
     * Returns a captured segment from the matched route.
     *
     * @param name the parameter name declared in the route pattern
     * @return the captured segment
     * @throws NullPointerException if the route has no parameter with that name
     */
    public String pathParam(String name) {
        return Objects.requireNonNull(pathParameters.get(name), () -> "Unknown path parameter: " + name);
    }

    /**
     * Converts a captured route segment.
     *
     * @param <T> the parsed value type
     * @param name the parameter name declared in the route pattern
     * @param parser the conversion function
     * @return the non-null parsed value
     * @throws NullPointerException if the parser is null or the parameter is unknown
     * @throws HttpException with status 400 if the parser throws a runtime exception or returns null
     */
    public <T> T pathParam(String name, Function<String, T> parser) {
        Objects.requireNonNull(parser, "parser");
        String value = pathParam(name);
        try {
            return Objects.requireNonNull(parser.apply(value));
        } catch (RuntimeException ignored) {
            throw new HttpException(400, "Invalid path parameter: " + name);
        }
    }

    /**
     * Gets or creates the session for the current request.
     *
     * @return a wrapper for the current session
     */
    public Session session() {
        return new Session(servletRequest.getSession());
    }

    /**
     * Changes the identifier of the current session, preserving its data.
     * Creates a session first if the request has none.
     */
    public void renewSessionId() {
        servletRequest.getSession();
        servletRequest.changeSessionId();
    }

    /**
     * Looks up the current session without creating one.
     *
     * @return the session if present
     */
    public Optional<Session> existingSession() {
        return Optional.ofNullable(servletRequest.getSession(false)).map(Session::new);
    }

    /**
     * Decodes UTF-8 query parameters, preserving repeated values in their original order.
     *
     * @return an immutable map of names to immutable value lists
     * @throws HttpException with status 400 for malformed input or 414 if the query exceeds
          8192 characters or 1000 parameters
     */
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

    /**
     * Decodes UTF-8 fields from a URL-encoded or multipart body. Multipart
     * fields and {@link #files()} share a single parse. For URL-encoded forms,
     * the limits are 1 MiB and 1000 parameters.
     *
     * @return an immutable map of form names to immutable lists in occurrence order
     * @throws HttpException with status 400 for malformed input, 413 for a body or form limit,
     or 415 for an unsupported media type
     */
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

    /**
     * Reads multipart uploads, sharing the parsed body with {@link #form()}.
     * Multipart limits include 4 MiB for the body, 2 MiB per upload,
     * 128 parts, and 8 KiB of headers per part.
     *
     * @return an immutable map of field names to immutable upload lists in occurrence order
     * @throws HttpException with status 400 for malformed input, 413 for a multipart limit,
     or 415 for a media type other than {@code multipart/form-data}
     */
    public Map<String, List<UploadedFile>> files() {
        requireMediaType("multipart/form-data");
        return multipart().files();
    }

    /**
     * Consumes and decodes an {@code application/json} body of up to 1 MiB.
     *
     * @param <T> the decoded value type
     * @param type the target class for deserialization
     * @return the decoded non-null value
     * @throws HttpException with status 400 for unreadable, invalid, or null JSON, 413 for a
     body over the limit, or 415 for an unsupported media type
     */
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
