package io.github.acwilan.laravel4j.core;

/** Processes an HTTP request and returns a response. */
@FunctionalInterface
public interface Handler {
    /** Handles an incoming request. */
    Response handle(Request request) throws Exception;
}
