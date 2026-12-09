package io.github.acwilan.laravel4j.redis;

import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Middleware;
import io.github.acwilan.laravel4j.core.RateLimiter;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.cache.CounterCacheStore;
import io.github.acwilan.laravel4j.core.cache.MemoryCacheStore;
import io.github.acwilan.laravel4j.core.scheduling.Scheduler;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.DatabaseSettings;
import io.github.acwilan.laravel4j.database.cache.PostgresCacheStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class CacheStoreContractTest {
    private static final Duration TTL = Duration.ofSeconds(30);
    private static final Duration SHORT_TTL = Duration.ofMillis(100);

    @Nested
    class Memory extends Contract {
        @Override
        Stores stores() {
            var store = new MemoryCacheStore();
            return new Stores(store, store);
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
    class Postgres extends Contract {
        private static final PostgreSQLContainer SERVER = new PostgreSQLContainer("postgres:18");
        private static Database database;

        @BeforeAll
        static void start() throws IOException {
            SERVER.start();
            database = new Database(new DatabaseSettings(SERVER.getJdbcUrl(), SERVER.getUsername(),
                    SERVER.getPassword()), 4);
            try (var migration = PostgresCacheStore.class.getResourceAsStream("postgres.sql")) {
                database.sql().execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        @AfterAll
        static void stop() {
            try (SERVER; var pool = database) {
                // Close the pool before stopping its server.
            }
        }

        @Override
        Stores stores() {
            String namespace = UUID.randomUUID().toString();
            return new Stores(new PostgresCacheStore(database.sql(), namespace),
                    new PostgresCacheStore(database.sql(), namespace));
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
    class Redis extends Contract {
        private static final GenericContainer<?> SERVER =
                new GenericContainer<>("redis:8.2-alpine").withExposedPorts(6379);

        @BeforeAll
        static void start() {
            SERVER.start();
        }

        @AfterAll
        static void stop() {
            SERVER.close();
        }

        @Override
        Stores stores() {
            String namespace = UUID.randomUUID().toString();
            URI uri = URI.create("redis://" + SERVER.getHost() + ":" + SERVER.getMappedPort(6379));
            return new Stores(new RedisCacheStore(uri, namespace), new RedisCacheStore(uri, namespace));
        }
    }

    abstract static class Contract {
        @Test
        void enforcesTheSameRouteQuotaAcrossConcurrentAppInstancesAndResetsAtTheBoundary() throws Exception {
            try (var stores = stores(); var client = HttpClient.newHttpClient()) {
                // Given
                var beforeReset = Clock.fixed(Instant.ofEpochSecond(119), ZoneOffset.UTC);
                var afterReset = Clock.offset(beforeReset, Duration.ofSeconds(1));
                Duration minute = Duration.ofMinutes(1);
                try (var first = start(new RateLimiter(stores.first(), beforeReset).route("reports", 1, minute));
                     var second = start(new RateLimiter(stores.second(), beforeReset).route("reports", 1, minute));
                     var reset = start(new RateLimiter(stores.second(), afterReset).route("reports", 1, minute))) {
                    // When
                    var responses = race(() -> send(client, first, "one"), () -> send(client, second, "two"));
                    var nextWindow = send(client, reset, "one");

                    // Then
                    assertThat(List.of(responses.first().statusCode(), responses.second().statusCode()))
                            .containsExactlyInAnyOrder(200, 429);
                    var rejected = responses.first().statusCode() == 429 ? responses.first() : responses.second();
                    var accepted = responses.first().statusCode() == 200 ? responses.first() : responses.second();
                    assertThat(rejected.body()).isEqualTo("Too Many Requests");
                    assertThat(rejected.headers().firstValue("Retry-After")).contains("1");
                    assertThat(rejected.headers().firstValue("X-RateLimit-Reset")).contains("120");
                    assertThat(rejected.headers().firstValue("X-RateLimit-Limit")).contains("1");
                    assertThat(rejected.headers().firstValue("X-RateLimit-Remaining")).contains("0");
                    assertThat(accepted.headers().firstValue("X-RateLimit-Limit")).contains("1");
                    assertThat(accepted.headers().firstValue("X-RateLimit-Remaining")).contains("0");
                    assertThat(accepted.headers().firstValue("Retry-After")).isEmpty();
                    assertThat(nextWindow.statusCode()).isEqualTo(200);
                }
            }
        }

        @Test
        void accountsHaveIndependentQuotasAcrossAppInstances() throws Exception {
            try (var stores = stores(); var client = HttpClient.newHttpClient()) {
                // Given the test header stands in for an authenticated account
                var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
                try (var first = start(new RateLimiter(stores.first(), clock)
                             .account("reports", 2, TTL, request -> request.header("Test-Account").orElseThrow()));
                     var second = start(new RateLimiter(stores.second(), clock)
                             .account("reports", 2, TTL, request -> request.header("Test-Account").orElseThrow()))) {
                    // When
                    var initial = send(client, first, "one");
                    var secondHit = send(client, second, "one");
                    var rejected = send(client, first, "one");
                    var otherAccount = send(client, second, "two");

                    // Then
                    assertThat(initial.headers().firstValue("X-RateLimit-Remaining")).contains("1");
                    assertThat(secondHit.statusCode()).isEqualTo(200);
                    assertThat(secondHit.headers().firstValue("X-RateLimit-Remaining")).contains("0");
                    assertThat(rejected.statusCode()).isEqualTo(429);
                    assertThat(otherAccount.statusCode()).isEqualTo(200);
                    assertThat(otherAccount.headers().firstValue("X-RateLimit-Remaining")).contains("1");
                }
            }
        }

        @Test
        void aLiveCounterKeepsItsOriginalExpiry() throws Exception {
            try (var stores = stores()) {
                // Given
                stores.first().increment("counter", Duration.ofSeconds(1), 2);

                // When
                stores.second().increment("counter", TTL, 2);

                // Then
                await().untilAsserted(() -> assertThat(stores.second().get("counter")).isEmpty());
                assertThat(stores.second().increment("counter", SHORT_TTL, 2)).isEqualTo(1);
            }
        }

        @Test
        void protectsTheOccurrenceAndSkipsTheNextMinuteWhileTheTaskIsRunning() throws Exception {
            try (var stores = stores(); var executor = Executors.newSingleThreadExecutor()) {
                // Given
                var minute = Clock.fixed(Instant.parse("2026-12-09T00:00:15Z"), ZoneOffset.UTC);
                var next = Clock.offset(minute, Duration.ofMinutes(1));
                var later = Clock.offset(minute, Duration.ofMinutes(2));
                var started = new CountDownLatch(1);
                var finish = new CountDownLatch(1);
                var runs = new AtomicInteger();
                var first = new Scheduler(minute);
                first.withoutOverlapping("task", "* * * * *", ZoneOffset.UTC, TTL, () -> {
                    runs.incrementAndGet();
                    started.countDown();
                    if (!finish.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Competing scheduler did not finish");
                    }
                });
                var duplicate = new Scheduler(minute);
                var overlapping = new Scheduler(next);
                var following = new Scheduler(later);
                for (var scheduler : List.of(duplicate, overlapping, following)) {
                    scheduler.withoutOverlapping("task", "* * * * *", ZoneOffset.UTC, TTL, runs::incrementAndGet);
                }

                // When
                var active = executor.submit(() -> first.runDue(stores.first()));
                try {
                    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                    assertThat(duplicate.runDue(stores.second())).isEmpty();
                    assertThat(overlapping.runDue(stores.second())).isEmpty();
                } finally {
                    finish.countDown();
                }
                assertThat(active.get(10, TimeUnit.SECONDS)).isEmpty();
                assertThat(duplicate.runDue(stores.second())).isEmpty();
                assertThat(overlapping.runDue(stores.second())).isEmpty();

                // Then
                assertThat(runs).hasValue(1);
                assertThat(following.runDue(stores.second())).isEmpty();
                assertThat(runs).hasValue(2);
            }
        }

        @Test
        void replacesAnExpiringValueWithAPersistentValue() throws Exception {
            try (var stores = stores()) {
                // Given
                stores.first().put("key", "old", TTL);

                // When
                stores.second().forever("key", "new");

                // Then
                assertThat(stores.first().get("key")).contains("new");
            }
        }

        @Test
        void removesLiveValuesOnce() throws Exception {
            try (var stores = stores()) {
                // Given
                stores.first().forever("key", "value");

                // When
                boolean removed = stores.second().forget("key");

                // Then
                assertThat(removed).isTrue();
                assertThat(stores.first().get("key")).isEmpty();
                assertThat(stores.first().forget("key")).isFalse();
            }
        }

        @Test
        void expiredValuesCanBeAddedAgain() throws Exception {
            try (var stores = stores()) {
                // Given
                stores.first().put("key", "old", SHORT_TTL);
                await().untilAsserted(() -> assertThat(stores.second().get("key")).isEmpty());

                // When
                boolean added = stores.second().add("key", "new", TTL);

                // Then
                assertThat(added).isTrue();
                assertThat(stores.first().get("key")).contains("new");
            }
        }

        @Test
        void onlyOneConcurrentInsertSucceeds() throws Exception {
            try (var stores = stores()) {
                // Given
                Callable<Boolean> first = () -> stores.first().add("key", "first", TTL);
                Callable<Boolean> second = () -> stores.second().add("key", "second", TTL);

                // When
                var results = race(first, second);

                // Then
                assertThat(results.first()).isNotEqualTo(results.second());
                assertThat(stores.first().get("key")).contains(results.first() ? "first" : "second");
            }
        }

        @Test
        void onlyOneConcurrentLockAcquisitionSucceeds() throws Exception {
            try (var stores = stores()) {
                // Given
                stores.first().forever("key", "value");
                var first = stores.first();
                var second = stores.second();

                // When
                var results = race(() -> first.tryLock("key", TTL), () -> second.tryLock("key", TTL));

                // Then
                assertThat(results.first().isPresent()).isNotEqualTo(results.second().isPresent());
                assertThat(first.get("key")).contains("value");
            }
        }

        @Test
        void onlyTheOwnerCanReleaseFromAnotherClient() throws Exception {
            try (var stores = stores()) {
                // Given
                UUID owner = stores.first().tryLock("key", TTL).orElseThrow();

                // When
                boolean rejected = stores.second().releaseLock("key", UUID.randomUUID());
                var blocked = stores.second().tryLock("key", TTL);
                boolean released = stores.second().releaseLock("key", owner);

                // Then
                assertThat(rejected).isFalse();
                assertThat(blocked).isEmpty();
                assertThat(released).isTrue();
                assertThat(stores.first().tryLock("key", TTL)).isPresent();
            }
        }

        @Test
        void expiredOwnerCannotReleaseReplacementLease() throws Exception {
            try (var stores = stores()) {
                // Given
                UUID oldOwner = stores.first().tryLock("key", SHORT_TTL).orElseThrow();

                // When
                UUID newOwner = await().until(() -> stores.second().tryLock("key", TTL), result -> result.isPresent())
                        .orElseThrow();
                boolean released = stores.first().releaseLock("key", oldOwner);

                // Then
                assertThat(newOwner).isNotEqualTo(oldOwner);
                assertThat(released).isFalse();
                assertThat(stores.first().tryLock("key", TTL)).isEmpty();
            }
        }

        abstract Stores stores();

        private static Application start(Middleware limiter) throws Exception {
            var router = new Router();
            router.group("/reports", limiter, reports -> reports.get("/", request -> Response.text(200, "report")));
            return Application.start("127.0.0.1", 0, router);
        }

        private static HttpResponse<String> send(HttpClient client, Application app, String account) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/reports"))
                    .header("Test-Account", account)
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }

        private static <T> Pair<T> race(Callable<T> first, Callable<T> second) throws Exception {
            var ready = new CountDownLatch(2);
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var a = executor.submit(() -> startTogether(ready, first));
                var b = executor.submit(() -> startTogether(ready, second));
                return new Pair<>(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            }
        }

        private static <T> T startTogether(CountDownLatch ready, Callable<T> action) throws Exception {
            ready.countDown();
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent cache operation did not start.");
            }
            return action.call();
        }
    }

    private record Pair<T>(T first, T second) {}

    private record Stores(CounterCacheStore first, CounterCacheStore second) implements AutoCloseable {
        @Override
        public void close() {
            if (first instanceof RedisCacheStore redisFirst && second instanceof RedisCacheStore redisSecond) {
                try (redisFirst; redisSecond) {
                    // Close both client pools even if closing one fails.
                }
            }
        }
    }
}
