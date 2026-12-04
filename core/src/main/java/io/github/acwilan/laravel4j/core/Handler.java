package io.github.acwilan.laravel4j.core;

@FunctionalInterface
public interface Handler {
    Response handle(Request request) throws Exception;
}
