package example.tasks;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.acwilan.laravel4j.core.AccountLinks;
import io.github.acwilan.laravel4j.core.ServiceProvider;
import io.github.acwilan.laravel4j.core.SessionAuth;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

final class DatabaseProvider implements ServiceProvider {
    private final Settings.Database settings;
    private final int poolSize;
    private HikariDataSource database;
    private Tasks tasks;
    private SessionAuth auth;

    DatabaseProvider(Settings.Database settings, int poolSize) {
        this.settings = settings;
        this.poolSize = poolSize;
    }

    @Override
    public void register() {
        var config = new HikariConfig();
        config.setJdbcUrl(settings.jdbcUrl());
        config.setUsername(settings.user());
        config.setPassword(settings.password());
        config.setMaximumPoolSize(poolSize);
        database = new HikariDataSource(config);
        auth = new SessionAuth(database);
        tasks = new Tasks(DSL.using(database, SQLDialect.POSTGRES));
    }

    AccountLinks links() {
        return new AccountLinks(database);
    }

    Tasks tasks() {
        return tasks;
    }

    SessionAuth auth() {
        return auth;
    }

    @Override
    public void close() {
        if (database != null) {
            database.close();
        }
    }
}
