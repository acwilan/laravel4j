package io.github.acwilan.laravel4j.core;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * An immutable HTTP response value. Handlers and middleware return it to
 * the framework, which writes the status, headers, and body to the client.
 * The framework omits the body for HEAD and statuses below 200, 204, and 304.
 */
public final class Response {
    private final int status;
    private final Map<String, String> headers;
    private final byte[] body;

    private Response(int status, Map<String, String> headers, byte[] body) {
        this.status = status;
        this.headers = headers;
        this.body = body;
    }

    /**
     * Creates a response with an empty body.
     *
     * @param status the HTTP response status
     * @return the response
     */
    public static Response empty(int status) {
        return new Response(status, Map.of(), new byte[0]);
    }

    /**
     * Creates a response from a defensive copy of the supplied bytes.
     *
     * @param status the HTTP response status
     * @param contentType the value of the Content-Type header
     * @param body the bytes to copy
     * @return the response
     */
    public static Response bytes(int status, String contentType, byte[] body) {
        return new Response(status, Map.of("Content-Type", contentType), body.clone());
    }

    /**
     * Creates a UTF-8 plain-text response.
     *
     * @param status the HTTP response status
     * @param body the text to send
     * @return the response
     */
    public static Response text(int status, String body) {
        return bytes(status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Creates a UTF-8 HTML response.
     *
     * @param status the HTTP response status
     * @param body the HTML to send
     * @return the response
     */
    public static Response html(int status, String body) {
        return bytes(status, "text/html; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Serializes a value as a UTF-8 JSON response.
     *
     * @param status the HTTP response status
     * @param body the value to serialize
     * @return the response
     * @throws IllegalArgumentException if the value cannot be serialized
     */
    public static Response json(int status, Object body) {
        return bytes(status, "application/json", Json.write(body).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Creates an empty 303 See Other response.
     *
     * @param location the value of the Location header
     * @return the redirect response
     */
    public static Response redirect(String location) {
        return empty(303).withHeader("Location", location);
    }

    /**
     * Copies the response with the specified header added or replaced using a case-insensitive name match.
     *
     * @param name the header name
     * @param value the header value
     * @return the updated response
     */
    public Response withHeader(String name, String value) {
        Map<String, String> updated = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        updated.putAll(headers);
        updated.put(name, value);
        return new Response(status, Collections.unmodifiableMap(updated), body);
    }

    /**
     * Returns the HTTP status code.
     *
     * @return the HTTP status code
     */
    public int status() {
        return status;
    }

    /**
     * Returns an unmodifiable map of response headers.
     *
     * @return an unmodifiable map of response headers
     */
    public Map<String, String> headers() {
        return headers;
    }

    /**
     * Returns a defensive copy of the body bytes.
     *
     * @return a defensive copy of the body bytes
     */
    public byte[] body() {
        return body.clone();
    }
}
