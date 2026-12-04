package io.github.acwilan.laravel4j.core;

/** Explicit startup hooks for a service and its routes. Use fresh providers for each application. */
public interface ServiceProvider extends AutoCloseable {
    /** Creates services this provider owns. */
    void register() throws Exception;

    /** Runs after all registrations, before the HTTP server starts accepting requests. */
    default void boot(Router router) throws Exception {
    }

    /** Releases owned resources, including any acquired during a failed registration. */
    @Override
    default void close() throws Exception {
    }
}
