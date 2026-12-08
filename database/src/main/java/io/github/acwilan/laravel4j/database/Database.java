package io.github.acwilan.laravel4j.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

import javax.sql.DataSource;
import java.util.function.Consumer;

public final class Database implements AutoCloseable {
    private final HikariDataSource pool;
    private final DSLContext sql;

    public Database(DatabaseSettings settings, int poolSize) {
        this(settings, poolSize, settings.dialect());
    }

    public Database(DatabaseSettings settings, int poolSize, SQLDialect dialect) {
        var config = new HikariConfig();
        config.setJdbcUrl(settings.jdbcUrl());
        config.setUsername(settings.user());
        config.setPassword(settings.password());
        config.setMaximumPoolSize(poolSize);
        pool = new HikariDataSource(config);
        sql = DSL.using(pool, dialect);
    }

    public DataSource dataSource() {
        return pool;
    }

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

    @Override
    public void close() {
        pool.close();
    }
}
