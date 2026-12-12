package io.github.acwilan.laravel4j.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

import javax.sql.DataSource;
import java.util.function.Consumer;

/**
 * Owns a Hikari JDBC pool and exposes jOOQ access to it. The JDBC driver must be
 * available at runtime. Close a standalone database when its consumers finish.
 * For databases obtained from {@link DatabaseConnections}, close the registry.
 */
public final class Database implements AutoCloseable {
    private final HikariDataSource pool;
    private final DSLContext sql;

    /**
     * Opens a pool using {@link DatabaseSettings#dialect()}.
     *
     * @param settings JDBC URL and credentials
     * @param poolSize maximum number of pooled connections
     */
    public Database(DatabaseSettings settings, int poolSize) {
        this(settings, poolSize, settings.dialect());
    }

    /**
     * Opens a pool and uses the supplied dialect for jOOQ SQL rendering.
     *
     * @param settings JDBC URL and credentials
     * @param poolSize maximum number of pooled connections
     * @param dialect SQL rendering dialect
     */
    public Database(DatabaseSettings settings, int poolSize, SQLDialect dialect) {
        var config = new HikariConfig();
        config.setJdbcUrl(settings.jdbcUrl());
        config.setUsername(settings.user());
        config.setPassword(settings.password());
        config.setMaximumPoolSize(poolSize);
        pool = new HikariDataSource(config);
        sql = DSL.using(pool, dialect);
    }

    /**
     * Exposes the pool for JDBC consumers such as migration runners.
     *
     * @return the data source owned by this database
     */
    public DataSource dataSource() {
        return pool;
    }

    /**
     * Exposes the pool-backed context for SQL outside a transaction callback.
     *
     * @return the shared jOOQ context
     */
    public DSLContext sql() {
        return sql;
    }

    /**
     * Runs the callback in a JDBC transaction. Use the supplied context for every statement.
     * The transaction commits on normal return and rolls back if the callback throws.
     * The callback borrows the transaction context for the duration of the call.
     *
     * @param work operations to execute with the supplied transaction context
     */
    public void transaction(Consumer<DSLContext> work) {
        sql.transaction(configuration -> work.accept(configuration.dsl()));
    }

    /** Closes the database connection pool. */
    @Override
    public void close() {
        pool.close();
    }
}
