package io.github.acwilan.laravel4j.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

import javax.sql.DataSource;
import java.util.function.Consumer;

/** Owns a connection pool and exposes transactional SQL access using {@link DatabaseSettings}. */
public final class Database implements AutoCloseable {
    private final HikariDataSource pool;
    private final DSLContext sql;

    /** Opens a connection pool using the dialect inferred from the database settings. */
    public Database(DatabaseSettings settings, int poolSize) {
        this(settings, poolSize, settings.dialect());
    }

    /** Opens a connection pool using an explicit SQL dialect. */
    public Database(DatabaseSettings settings, int poolSize, SQLDialect dialect) {
        var config = new HikariConfig();
        config.setJdbcUrl(settings.jdbcUrl());
        config.setUsername(settings.user());
        config.setPassword(settings.password());
        config.setMaximumPoolSize(poolSize);
        pool = new HikariDataSource(config);
        sql = DSL.using(pool, dialect);
    }

    /** Returns the pooled data source. */
    public DataSource dataSource() {
        return pool;
    }

    /** Returns the jOOQ context for this database. */
    public DSLContext sql() {
        return sql;
    }

    /**
     * Runs the callback in a JDBC transaction. Use the supplied context for every statement.
     * The transaction commits on normal return and rolls back if the callback throws.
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
