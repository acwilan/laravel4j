package io.github.acwilan.laravel4j.core;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/** Holds the status, headers and body returned to the HTTP client. */
public final class Response {
    private final int status;
    private final Map<String, String> headers;
    private final byte[] body;

    private Response(int status, Map<String, String> headers, byte[] body) {
        this.status = status;
        this.headers = headers;
        this.body = body;
    }

    /** Creates an empty response with the given status. */
    public static Response empty(int status) {
        return new Response(status, Map.of(), new byte[0]);
    }

    /** Creates a response with bytes and an explicit content type. */
    public static Response bytes(int status, String contentType, byte[] body) {
        return new Response(status, Map.of("Content-Type", contentType), body.clone());
    }

    /** Creates a plain-text response. */
    public static Response text(int status, String body) {
        return bytes(status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /** Creates an HTML response. */
    public static Response html(int status, String body) {
        return bytes(status, "text/html; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /** Creates a JSON response. */
    public static Response json(int status, Object body) {
        return bytes(status, "application/json", Json.write(body).getBytes(StandardCharsets.UTF_8));
    }

    /** Creates a redirect to the supplied location. */
    public static Response redirect(String location) {
        return empty(303).withHeader("Location", location);
    }

    /** Returns a response with the specified header set. */
    public Response withHeader(String name, String value) {
        Map<String, String> updated = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        updated.putAll(headers);
        updated.put(name, value);
        return new Response(status, Collections.unmodifiableMap(updated), body);
    }

    /** Returns the HTTP response status. */
    public int status() {
        return status;
    }

    /** Returns the response headers. */
    public Map<String, String> headers() {
        return headers;
    }

    /** Returns the response body bytes. */
    public byte[] body() {
        return body.clone();
    }
}
