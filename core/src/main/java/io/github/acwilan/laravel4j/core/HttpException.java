package io.github.acwilan.laravel4j.core;

/** Signals an HTTP failure with a response status. */
public final class HttpException extends RuntimeException {
    private final int status;

    /** Creates an HTTP failure with the given status and message. */
    public HttpException(int status, String message) {
        super(message);
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("Expected an HTTP error status");
        }
        this.status = status;
    }

    /** Returns the HTTP response status. */
    public int status() {
        return status;
    }
}
