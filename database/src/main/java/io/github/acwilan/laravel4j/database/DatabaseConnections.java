package io.github.acwilan.laravel4j.database;

import java.util.HashMap;
import java.util.Map;

/** Owns the lazily opened pools for an application's configured connections. */
public final class DatabaseConnections implements AutoCloseable {
    private final String defaultName;
    private final Map<String, Connection> configurations;
    private final Map<String, Database> opened = new HashMap<>();
    private boolean closed;

    /** Configures named database connections and their default. */
    public DatabaseConnections(String defaultName, Map<String, Connection> configurations) {
        this.configurations = Map.copyOf(configurations);
        if (!this.configurations.containsKey(defaultName)) {
            throw new IllegalArgumentException("Default database connection is not configured: " + defaultName);
        }
        this.defaultName = defaultName;
    }

    /** Returns the default database connection. */
    public Database connection() {
        return connection(defaultName);
    }

    /** Returns a shared connection. Close the registry at application shutdown. */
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

    /** Closes the initialized connection pools. */
    @Override
    public synchronized void close() {
        closed = true;
        opened.values().forEach(Database::close);
        opened.clear();
    }

    /** Settings for a named database pool. */
    public record Connection(DatabaseSettings settings, int poolSize) {}
}
