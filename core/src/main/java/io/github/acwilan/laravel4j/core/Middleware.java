package io.github.acwilan.laravel4j.core;

/** Wraps or short-circuits request handling. */
@FunctionalInterface
public interface Middleware {
    /** Processes a request and may delegate to the next handler. */
    Response handle(Request request, Handler next) throws Exception;
}
