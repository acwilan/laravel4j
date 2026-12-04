package io.github.acwilan.laravel4j.core;

public final class HttpException extends RuntimeException {
    private final int status;

    public HttpException(int status, String message) {
        super(message);
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("Expected an HTTP error status");
        }
        this.status = status;
    }

    public int status() {
        return status;
    }
}
