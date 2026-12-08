package example.tasks;

import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.Database;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueBackend;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import io.github.acwilan.laravel4j.database.queue.SqsQueue;
import io.github.acwilan.laravel4j.redis.RedisQueue;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class QueueBackendIT {
    private static final Duration LEASE = Duration.ofSeconds(20);
    private static final URI REDIS = URI.create("redis://127.0.0.1:6379");
    private static final URI SQS = URI.create("http://127.0.0.1:9324");

    @ParameterizedTest
    @EnumSource(Backend.class)
    void listsInspectsAndRetriesFailures(Backend backend) throws Exception {
        withBackend(backend, queue -> {
            // Given
            var id = queue.dispatch("example", "test payload 🎯", 1, Duration.ZERO);
            var failing = worker(queue, job -> { throw new IllegalArgumentException(); });

            // When
            awaitWork(failing);
            var listing = queue.failedJobs(10);
            var inspected = queue.failedJob(id);
            var beforeRetry = queue.status();
            boolean retriedFirst;
            boolean retriedSecond;
            try (var executor = Executors.newFixedThreadPool(2)) {
                var retryFirst = executor.submit(() -> queue.retry(id));
                var retrySecond = executor.submit(() -> queue.retry(id));
                retriedFirst = retryFirst.get(10, TimeUnit.SECONDS);
                retriedSecond = retrySecond.get(10, TimeUnit.SECONDS);
            }
            var handled = new ArrayList<PostgresQueue.Job>();
            awaitWork(worker(queue, handled::add));

            // Then
            assertThat(listing).containsExactly(inspected.orElseThrow());
            assertThat(inspected.orElseThrow()).satisfies(job -> {
                assertThat(job.id()).isEqualTo(id);
                assertThat(job.payload()).isEqualTo("test payload 🎯");
                assertThat(job.attempts()).isEqualTo(1);
                assertThat(job.error()).isEqualTo(IllegalArgumentException.class.getName());
            });
            assertThat(beforeRetry.failed()).isEqualTo(1);
            assertThat(beforeRetry.approximate()).isEqualTo(backend == Backend.SQS);
            assertThat(List.of(retriedFirst, retriedSecond)).containsExactlyInAnyOrder(true, false);
            assertThat(queue.retry(id)).isFalse();
            assertThat(queue.failedJobs(10)).isEmpty();
            assertThat(handled).containsExactly(new PostgresQueue.Job(id, "example", "test payload 🎯", 1));
        });
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void releasesRetriesWithBackoffAndArchivesAnExpiredFinalLease(Backend backend) throws Exception {
        withBackend(backend, queue -> {
            // Given
            var id = queue.dispatch("example", "", 2, Duration.ofSeconds(1));
            var first = claim(queue, 20_000);

            // When
            first.fail("First attempt failed");
            var duringBackoff = queue.poll(20_000);
            var last = claim(queue, 1_000);
            first.complete();
            var finalizer = worker(queue, job -> { throw new AssertionError("Exhausted job was executed"); });
            awaitWork(finalizer);

            // Then
            assertThat(duringBackoff.reservation()).isEmpty();
            assertThat(last.job()).isEqualTo(new PostgresQueue.Job(id, "example", "", 2));
            assertThat(queue.failedJob(id)).hasValueSatisfying(job -> {
                assertThat(job.attempts()).isEqualTo(2);
                assertThat(job.error()).isEqualTo("Final attempt lease expired");
            });
        });
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void shutdownAcknowledgesCurrentJobAndLeavesNextJobAvailable(Backend backend) throws Exception {
        withBackend(backend, queue -> {
            // Given
            var first = queue.dispatch("example", "first", 1, Duration.ZERO);
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var handled = new ArrayList<UUID>();
            var worker = worker(queue, job -> {
                handled.add(job.id());
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting for the shutdown request");
                }
            });

            // When
            UUID second;
            try (var executor = Executors.newSingleThreadExecutor()) {
                var running = executor.submit(() -> {
                    worker.run(Duration.ofMillis(25));
                    return null;
                });
                try {
                    assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                    second = queue.dispatch("example", "second", 1, Duration.ZERO);
                    worker.stop();
                } finally {
                    release.countDown();
                }
                running.get(10, TimeUnit.SECONDS);
            }

            // Then
            assertThat(handled).containsExactly(first);
            var remaining = claim(queue, 20_000);
            assertThat(remaining.job().id()).isEqualTo(second);
            remaining.complete();
            assertThat(queue.failedJobs(10)).isEmpty();
        });
    }

    private static QueueWorker worker(QueueBackend queue, QueueWorker.Handler handler) {
        return new QueueWorker(queue, Map.of("example", handler), LEASE);
    }

    private static void awaitWork(QueueWorker worker) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            if (worker.workOne()) {
                return;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("No queue work became available");
    }

    private static QueueBackend.Reservation claim(QueueBackend queue, long leaseMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            var poll = queue.poll(leaseMillis);
            if (poll.reservation().isPresent()) {
                return poll.reservation().orElseThrow();
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("No reservation became available");
    }

    private static void withBackend(Backend backend, QueueTest test) throws Exception {
        var environment = Environment.system();
        if (backend != Backend.POSTGRES) {
            assumeTrue(environment.getOrDefault("QUEUE_BACKEND_TESTS", "false", Boolean::parseBoolean));
        }
        if (backend == Backend.REDIS) {
            try (var redis = new RedisQueue(REDIS, UUID.randomUUID().toString())) {
                test.run(redis);
            }
            return;
        }
        try (var fixture = new PostgresFixture(Settings.database(environment))) {
            var settings = fixture.settings();
            Flyway.configure().dataSource(settings.jdbcUrl(), settings.user(), settings.password()).load().migrate();
            try (var database = new Database(settings, 4)) {
                if (backend == Backend.POSTGRES) {
                    test.run(new PostgresQueue(database.sql()));
                } else {
                    withSqs(database, test);
                }
            }
        }
    }

    private static void withSqs(Database database, QueueTest test) throws Exception {
        try (var sqs = SqsClient.builder().endpointOverride(SQS).region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .build()) {
            String name = "test-" + UUID.randomUUID();
            String queueUrl = sqs.createQueue(request -> request.queueName(name)).queueUrl();
            try {
                test.run(new SqsQueue(sqs, queueUrl, database.sql()));
            } finally {
                sqs.deleteQueue(request -> request.queueUrl(queueUrl));
            }
        }
    }

    private enum Backend {
        POSTGRES, REDIS, SQS
    }

    @FunctionalInterface
    private interface QueueTest {
        void run(QueueBackend queue) throws Exception;
    }
}
