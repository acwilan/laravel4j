package io.github.acwilan.laravel4j.core;

/**
 * Wraps a route handler or returns a response early. Group middleware runs
 * in outer-to-inner order as each layer calls the next handler. A layer may
 * inspect or replace the returned response on the way back.
 *
 * @see Router.Group
 */
@FunctionalInterface
public interface Middleware {
    /**
     * Processes a request and optionally calls the next layer.
     *
     * @param request the request for the matched route
     * @param next the remaining middleware chain or the route handler
     * @return the non-null response to send
     * @throws Exception if middleware or delegated handling fails
     */
    Response handle(Request request, Handler next) throws Exception;
}
