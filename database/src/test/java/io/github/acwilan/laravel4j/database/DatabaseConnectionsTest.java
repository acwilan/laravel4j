package io.github.acwilan.laravel4j.database;

import com.zaxxer.hikari.HikariDataSource;
import io.github.acwilan.laravel4j.core.Environment;
import org.flywaydb.core.Flyway;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

class DatabaseConnectionsTest {
    @TempDir
    Path directory;

    @Test
    void selectsNamedConnectionsAndClosesTheirPools() {
        // Given
        var environment = new Environment(Map.of(
                "DB_PRIMARY_URL", "jdbc:sqlite:" + directory.resolve("primary.db"),
                "DB_SECONDARY_URL", "jdbc:sqlite:" + directory.resolve("secondary.db")));
        var connections = new DatabaseConnections("primary", Map.of(
                "primary", new DatabaseConnections.Connection(DatabaseSettings.named(environment, "primary"), 1),
                "secondary", new DatabaseConnections.Connection(DatabaseSettings.named(environment, "secondary"), 1)));

        // When
        try (connections) {
            var primary = connections.connection();
            var secondary = connections.connection("secondary");
            primary.sql().execute("CREATE TABLE primary_only (id INTEGER)");
            secondary.sql().execute("CREATE TABLE secondary_only (id INTEGER)");

            // Then
            assertThat(connections.connection("primary")).isSameAs(primary);
            assertThat(primary.sql().fetch("SELECT name FROM sqlite_master").getValues("name", String.class))
                    .containsExactly("primary_only");
            assertThat(secondary.sql().fetch("SELECT name FROM sqlite_master").getValues("name", String.class))
                    .containsExactly("secondary_only");
            assertThatThrownBy(() -> connections.connection("unknown")).isInstanceOf(IllegalArgumentException.class);

            connections.close();
            assertThat(((HikariDataSource) primary.dataSource()).isClosed()).isTrue();
            assertThat(((HikariDataSource) secondary.dataSource()).isClosed()).isTrue();
            assertThatThrownBy(connections::connection).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void reportsInvalidConfigurationWithoutExposingTheUrl() {
        // Given
        var environment = new Environment(Map.of("DB_REPORTING_URL", "jdbc:unsupported:secret"));

        // When / Then
        assertThatThrownBy(() -> DatabaseSettings.named(environment, "reporting"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid environment variable DB_REPORTING_URL")
                .hasNoCause();
    }

    @Test
    void migratesAndRunsTransactionalCrudOnSqlite() {
        // Given
        String url = "jdbc:sqlite:" + directory.resolve("widgets.db");

        // When / Then
        verifyDatabase(url, "", "", SQLDialect.SQLITE);
    }

    @EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
    @ParameterizedTest
    @CsvSource({
            "postgres:18, POSTGRES",
            "mysql:8.4, MYSQL",
            "mariadb:11.4, MARIADB",
            "mcr.microsoft.com/mssql/server:2022-latest, DEFAULT"
    })
    void migratesAndRunsTransactionalCrudOnServer(String image, SQLDialect dialect) throws SQLException {
        // Given
        try (var server = switch (dialect) {
            case POSTGRES -> new PostgreSQLContainer(image);
            case MYSQL -> new MySQLContainer(image);
            case MARIADB -> new MariaDBContainer(image);
            case DEFAULT -> new MSSQLServerContainer(image).acceptLicense();
            default -> throw new IllegalArgumentException("Unexpected dialect " + dialect);
        }) {
            server.start();
            String url = server.getJdbcUrl();
            if (dialect == SQLDialect.DEFAULT) {
                try (var connection = DriverManager.getConnection(url, server.getUsername(), server.getPassword());
                     var statement = connection.createStatement()) {
                    statement.execute("CREATE DATABASE compatibility");
                }
                url += ";databaseName=compatibility";
            }

            // When / Then
            verifyDatabase(url, server.getUsername(), server.getPassword(), dialect);
        }
    }

    private static void verifyDatabase(String url, String user, String password, SQLDialect dialect) {
        // Given
        var environment = new Environment(Map.of(
                "DB_TEST_URL", url, "DB_TEST_USER", user, "DB_TEST_PASSWORD", password));
        var settings = DatabaseSettings.named(environment, "test");
        // An unused connection has no live server. Selecting test must only open its pool.
        var unused = new DatabaseSettings("jdbc:unsupported:unused", "", "");
        try (var connections = new DatabaseConnections("unused", Map.of(
                "unused", new DatabaseConnections.Connection(unused, 1),
                "test", new DatabaseConnections.Connection(settings, 4)))) {
            var database = connections.connection("test");
            var widgets = table(name("widgets"));
            var id = field(name("id"), Integer.class);
            var label = field(name("label"), String.class);

            // When
            var migration = Flyway.configure().dataSource(database.dataSource())
                    .locations("classpath:db/compatibility").load().migrate();
            database.transaction(sql -> sql.insertInto(widgets, id, label).values(1, "created").execute());
            database.transaction(sql -> sql.update(widgets).set(label, "updated").where(id.eq(1)).execute());

            // Then
            assertThat(database.sql().dialect()).isEqualTo(dialect);
            assertThat(migration.migrationsExecuted).isOne();
            assertThat(database.sql().select(label).from(widgets).where(id.eq(1)).fetchOne(label))
                    .isEqualTo("updated");

            // When
            assertThatThrownBy(() -> database.transaction(sql -> {
                sql.update(widgets).set(label, "rolled back").where(id.eq(1)).execute();
                sql.insertInto(widgets, id, label).values(2, "rolled back").execute();
                throw new IllegalStateException("roll back");
            })).isInstanceOf(IllegalStateException.class).hasMessage("roll back");

            // Then
            assertThat(database.sql().select(label).from(widgets).fetch(label)).containsExactly("updated");

            // When
            database.transaction(sql -> sql.deleteFrom(widgets).where(id.eq(1)).execute());

            // Then
            assertThat(database.sql().fetchCount(widgets)).isZero();
        }
    }
}
