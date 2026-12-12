package io.github.acwilan.laravel4j.core;

/**
 * Defines startup and shutdown hooks for services and routes. Supply fresh
 * providers to each {@link Application}. Register services before wiring
 * routes in {@link #boot(Router)}. The application closes providers in reverse
 * registration order on shutdown or startup failure.
 */
public interface ServiceProvider extends AutoCloseable {
    /**
     * Creates or acquires the services owned by this provider.
     *
     * @throws Exception if service initialization fails and startup must stop
     */
    void register() throws Exception;

    /**
     * Configures the application after all providers have registered and before the server starts.
     *
     * @param router the application router that this provider can configure
     * @throws Exception if boot fails and startup must stop
     */
    default void boot(Router router) throws Exception {
    }

    /**
     * Releases owned resources, including any acquired before a failed registration.
     *
     * @throws Exception if owned resources cannot be released
     */
    @Override
    default void close() throws Exception {
    }
}
