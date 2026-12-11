package example.tasks;

import io.github.acwilan.laravel4j.core.AccountLinks;
import io.github.acwilan.laravel4j.core.ServiceProvider;
import io.github.acwilan.laravel4j.core.SessionAuth;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import org.jooq.SQLDialect;

import java.sql.SQLException;

/** Registers the Tasks database and its connection settings. */
final class DatabaseProvider implements ServiceProvider {
    private final DatabaseSettings settings;
    private final int poolSize;
    private Database database;
    private Tasks tasks;
    private SessionAuth auth;

    DatabaseProvider(DatabaseSettings settings, int poolSize) {
        this.settings = settings;
        this.poolSize = poolSize;
    }

    @Override
    public void register() {
        database = new Database(settings, poolSize, SQLDialect.POSTGRES);
        auth = new SessionAuth(database.dataSource());
        tasks = new Tasks(database);
    }

    @Override
    public void close() {
        if (database != null) {
            database.close();
        }
    }

    boolean isReady() throws SQLException {
        try (var connection = database.dataSource().getConnection()) {
            return connection.isValid(2);
        }
    }

    AccountLinks links() {
        return new AccountLinks(database.dataSource());
    }

    Tasks tasks() {
        return tasks;
    }

    SessionAuth auth() {
        return auth;
    }
}
