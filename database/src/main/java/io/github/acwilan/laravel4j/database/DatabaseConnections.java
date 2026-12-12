package io.github.acwilan.laravel4j.database;

import java.util.HashMap;
import java.util.Map;

/**
 * Owns the lazily opened pools for an application's configured connections.
 * Lookups share one database per name, including the default lookup. Consumers
 * borrow those databases for the lifetime of the registry.
 */
public final class DatabaseConnections implements AutoCloseable {
    private final String defaultName;
    private final Map<String, Connection> configurations;
    private final Map<String, Database> opened = new HashMap<>();
    private boolean closed;

    /**
     * Copies the connection configuration. Pools open on first use.
     *
     * @param defaultName name used by {@link #connection()}
     * @param configurations pool configuration by name
     * @throws IllegalArgumentException if the default name is missing
     */
    public DatabaseConnections(String defaultName, Map<String, Connection> configurations) {
        this.configurations = Map.copyOf(configurations);
        if (!this.configurations.containsKey(defaultName)) {
            throw new IllegalArgumentException("Default database connection is not configured: " + defaultName);
        }
        this.defaultName = defaultName;
    }

    /**
     * Looks up the default connection.
     *
     * @return the registry-owned default database
     * @throws IllegalStateException if the registry is closed
     */
    public Database connection() {
        return connection(defaultName);
    }

    /**
     * Looks up a shared database, opening its pool if needed.
     *
     * @param name configured connection name
     * @return the registry-owned database for the name
     * @throws IllegalArgumentException if the name is unknown
     * @throws IllegalStateException if the registry is closed
     */
    public synchronized Database connection(String name) {
        if (closed) {
            throw new IllegalStateException("Database connections are closed");
        }
        Connection configuration = configurations.get(name);
        if (configuration == null) {
            throw new IllegalArgumentException("Unknown database connection: " + name);
        }
        return opened.computeIfAbsent(name, ignored -> new Database(configuration.settings(), configuration.poolSize()));
    }

    /**
     * Closes all initialized pools and prevents further lookups.
     */
    @Override
    public synchronized void close() {
        closed = true;
        opened.values().forEach(Database::close);
        opened.clear();
    }

    /**
     * Settings for a named database pool.
     *
     * @param settings JDBC URL and credentials
     * @param poolSize maximum number of pooled connections
     */
    public record Connection(DatabaseSettings settings, int poolSize) {}
}
