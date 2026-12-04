package io.github.acwilan.laravel4j.core;

@FunctionalInterface
public interface Middleware {
    Response handle(Request request, Handler next) throws Exception;
}
