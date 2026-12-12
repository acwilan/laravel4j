package io.github.acwilan.laravel4j.core;

/** Processes an HTTP request and returns a response. */
@FunctionalInterface
public interface Handler {
    /**
     * Processes a request during dispatch.
     *
     * @param request the request for the matched route
     * @return the non-null response to send
     * @throws HttpException to respond with an explicit error status and public message
     * @throws Exception if request processing fails
     */
    Response handle(Request request) throws Exception;
}
