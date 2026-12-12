package io.github.acwilan.laravel4j.core;

/**
 * Signals an HTTP failure that {@link Application} renders as plain text.
 * Use a message safe to expose to clients.
 */
public final class HttpException extends RuntimeException {
    private final int status;

    /**
     * Creates a failure with a public response message.
     *
     * @param status the HTTP status from 400 to 599
     * @param message the text to send to the client
     * @throws IllegalArgumentException if the status is outside the error range
     */
    public HttpException(int status, String message) {
        super(message);
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("Expected an HTTP error status");
        }
        this.status = status;
    }

    /**
     * Returns the status to send to the client.
     *
     * @return the HTTP error status
     */
    public int status() {
        return status;
    }
}
