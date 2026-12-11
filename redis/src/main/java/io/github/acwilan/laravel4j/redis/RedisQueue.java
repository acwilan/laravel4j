package io.github.acwilan.laravel4j.redis;

import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue.Job;
import io.github.acwilan.laravel4j.database.queue.QueueBackend;
import redis.clients.jedis.JedisPooled;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A queue backed by Redis hashes and sorted sets. */
public final class RedisQueue implements QueueBackend, AutoCloseable {
    private static final String SCRIPT = script();
    private static final long MAX_DURATION_MILLIS = Duration.ofDays(365).toMillis();

    private final JedisPooled client;
    private final List<String> keys;

    /** Creates a Redis queue in the given namespace. */
    public RedisQueue(URI uri, String namespace) {
        if (!namespace.matches("[A-Za-z0-9:_-]+")) {
            throw new IllegalArgumentException("Invalid Redis queue namespace.");
        }
        String prefix = "laravel4j:queue:{" + namespace + "}:";
        keys = List.of(prefix + "entries", prefix + "active", prefix + "leased", prefix + "failed");
        client = new JedisPooled(uri);
    }

    /** Loads the Redis connection from the application environment. */
    public static RedisQueue from(Environment environment, String namespace) {
        return new RedisQueue(environment.required("REDIS_URL", RedisStore::parseUri), namespace);
    }

    /** {@inheritDoc} */
    @Override
    public UUID dispatch(String type, String payload, int maxAttempts, Duration backoff) {
        long millis = QueueBackend.validateDispatch(type, payload, maxAttempts, backoff);
        validateDuration(millis, 0);
        UUID id = UUID.randomUUID();
        eval("dispatch", id.toString(), type, payload, Integer.toString(maxAttempts), Long.toString(millis));
        return id;
    }

    /** {@inheritDoc} */
    @Override
    public QueueStatus status() {
        var counts = (List<?>) eval("status");
        return new QueueStatus((long) counts.get(0), (long) counts.get(1), (long) counts.get(2),
                (long) counts.get(3), false);
    }

    /** {@inheritDoc} */
    @Override
    public List<FailedJob> failedJobs(int limit) {
        var rows = (List<?>) eval("list", Integer.toString(QueueBackend.validateLimit(limit)));
        return rows.stream().map(row -> failure((List<?>) row)).toList();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<FailedJob> failedJob(UUID id) {
        var row = (List<?>) eval("failed", id.toString());
        return row.isEmpty() ? Optional.empty() : Optional.of(failure(row));
    }

    /** {@inheritDoc} */
    @Override
    public boolean retry(UUID id) {
        return (long) eval("retry", id.toString()) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public Poll poll(long leaseMillis) {
        validateDuration(leaseMillis, 1);
        String token = UUID.randomUUID().toString();
        var row = (List<?>) eval("poll", "", token, Long.toString(leaseMillis));
        if (row.size() < 2) {
            return new Poll(Optional.empty(), !row.isEmpty());
        }
        var job = new Job(UUID.fromString((String) row.get(0)), (String) row.get(1), (String) row.get(2),
                Math.toIntExact((long) row.get(3)));
        return new Poll(Optional.of(new RedisReservation(job, token)), false);
    }

    /** Closes the Redis queue connection. */
    @Override
    public void close() {
        client.close();
    }

    private Object eval(String... arguments) {
        return client.eval(SCRIPT, keys, List.of(arguments));
    }

    private static FailedJob failure(List<?> row) {
        return new FailedJob(UUID.fromString((String) row.get(0)), (String) row.get(1), (String) row.get(2),
                Math.toIntExact((long) row.get(3)), (String) row.get(4), Instant.ofEpochMilli((long) row.get(5)));
    }

    private static void validateDuration(long millis, long minimum) {
        if (millis < minimum || millis > MAX_DURATION_MILLIS) {
            throw new IllegalArgumentException("Redis queue duration must be between " + minimum + " ms and 365 days.");
        }
    }

    private static String script() {
        try (var source = RedisQueue.class.getResourceAsStream("queue.lua")) {
            return new String(source.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** A Redis job reservation bound to its current lease. */
    private final class RedisReservation implements Reservation {
        private final Job job;
        private final String token;

        private RedisReservation(Job job, String token) {
            this.job = job;
            this.token = token;
        }

        @Override
        public Job job() {
            return job;
        }

        @Override
        public void complete() {
            eval("complete", job.id().toString(), token);
        }

        @Override
        public void fail(String error) {
            eval("fail", job.id().toString(), token, error);
        }
    }
}
