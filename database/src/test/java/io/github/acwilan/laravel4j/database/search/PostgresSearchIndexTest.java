package io.github.acwilan.laravel4j.database.search;

import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
class PostgresSearchIndexTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    @BeforeAll
    static void startPostgres() {
        POSTGRES.start();
    }

    @AfterAll
    static void stopPostgres() {
        POSTGRES.stop();
    }

    @Test
    void indexesRanksAndPaginatesWithinOneIndex() throws Exception {
        // Given
        try (var database = database("pagination")) {
            migrateSearch(database);
            var articles = new PostgresSearchIndex(database.sql(), "articles");
            var other = new PostgresSearchIndex(database.sql(), "other");
            articles.upsert(new SearchIndex.Document("a", "Running outdoors"));
            articles.upsert(new SearchIndex.Document("b", "Running outdoors"));
            other.upsert(new SearchIndex.Document("c", "Running outdoors"));

            // When
            var first = articles.search("runs", 1, 1);
            var second = articles.search("runs", 2, 1);
            var beyond = articles.search("runs", 3, 1);
            var browse = articles.search(" ", 1, 3);

            // Then
            assertThat(first).isEqualTo(new SearchIndex.Page(List.of("a"), 1, 1, true));
            assertThat(second).isEqualTo(new SearchIndex.Page(List.of("b"), 2, 1, false));
            assertThat(beyond).isEqualTo(new SearchIndex.Page(List.of(), 3, 1, false));
            assertThat(browse.ids()).containsExactly("a", "b");
        }
    }

    @Test
    void retriesFailedIndexingAndReconcilesAgainstTheDatabase() throws Exception {
        // Given
        try (var database = database("queue")) {
            for (String migration : List.of("V5__create_job_queue.sql", "V6__add_queue_operations.sql")) {
                var path = Path.of("../cli/src/main/resources/starter/src/main/resources/db/migration", migration);
                database.sql().execute(Files.readString(path));
            }
            database.sql().execute("CREATE TABLE articles (id text PRIMARY KEY, body text NOT NULL)");
            database.sql().execute("INSERT INTO articles VALUES ('a', 'Initial article')");
            var queue = new PostgresQueue(database.sql());
            var index = new PostgresSearchIndex(database.sql(), "articles");
            var handler = IndexingJob.handler(index, id -> database.sql()
                    .fetchOptional("SELECT body FROM articles WHERE id = ?", id)
                    .map(row -> new SearchIndex.Document(id, row.get("body", String.class))));
            var worker = new QueueWorker(queue, Map.of("article.index", handler), Duration.ofSeconds(10));
            var job = queue.dispatch("article.index", "a", 1, Duration.ZERO);

            // When
            assertThat(worker.workOne()).isTrue();

            // Then
            var failure = queue.failedJob(job).orElseThrow();
            assertThat(failure.attempts()).isOne();
            assertThat(failure.error()).isEqualTo(DataAccessException.class.getName());
            assertThat(database.sql().fetchValue("SELECT body FROM articles")).isEqualTo("Initial article");

            // Given
            migrateSearch(database);
            database.sql().execute("UPDATE articles SET body = 'Updated article' WHERE id = 'a'");

            // When
            assertThat(queue.retry(job)).isTrue();
            assertThat(worker.workOne()).isTrue();

            // Then
            assertThat(queue.failedJob(job)).isEmpty();
            assertThat(index.search("updated", 1, 10).ids()).containsExactly("a");
            assertThat(index.search("initial", 1, 10).ids()).isEmpty();

            // When
            database.sql().execute("UPDATE articles SET body = 'Revised article' WHERE id = 'a'");
            queue.dispatch("article.index", "a", 1, Duration.ZERO);
            assertThat(worker.workOne()).isTrue();

            // Then
            assertThat(index.search("revised", 1, 10).ids()).containsExactly("a");
            assertThat(index.search("updated", 1, 10).ids()).isEmpty();

            // When
            database.sql().execute("DELETE FROM articles WHERE id = 'a'");
            queue.dispatch("article.index", "a", 1, Duration.ZERO);
            assertThat(worker.workOne()).isTrue();

            // Then
            assertThat(index.search("", 1, 10).ids()).isEmpty();
        }
    }

    private static Database database(String schema) {
        try (var admin = new Database(new DatabaseSettings(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()), 1)) {
            admin.sql().execute("CREATE SCHEMA " + schema);
        }
        return new Database(new DatabaseSettings(POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema,
                POSTGRES.getUsername(), POSTGRES.getPassword()), 2);
    }

    private static void migrateSearch(Database database) throws IOException {
        try (var migration = PostgresSearchIndex.class.getResourceAsStream("postgres.sql")) {
            database.sql().execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
