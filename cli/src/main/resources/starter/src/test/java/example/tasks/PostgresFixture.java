package example.tasks;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

final class PostgresFixture implements AutoCloseable {
    private final Settings.Database database;
    private final String schema = "test_" + UUID.randomUUID().toString().replace("-", "");

    PostgresFixture(Settings.Database database) throws SQLException {
        this.database = database;
        execute("CREATE SCHEMA " + schema);
    }

    Settings.Database settings() {
        String url = database.jdbcUrl();
        String separator = url.contains("?") ? "&" : "?";
        return new Settings.Database(url + separator + "currentSchema=" + schema,
                database.user(), database.password());
    }

    Connection connect() throws SQLException {
        var settings = settings();
        return DriverManager.getConnection(settings.jdbcUrl(), settings.user(), settings.password());
    }

    private void execute(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(database.jdbcUrl(), database.user(), database.password());
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Override
    public void close() throws SQLException {
        execute("DROP SCHEMA " + schema + " CASCADE");
    }
}
