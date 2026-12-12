package io.github.acwilan.laravel4j.redis;

import io.github.acwilan.laravel4j.core.Environment;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.params.SetParams;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/**
 * Synchronous get, set, and delete operations for Redis string keys and values.
 * Use a {@code redis://} URI, or {@code rediss://} for TLS. The URI can include
 * credentials and a database index, as in {@code redis://127.0.0.1:6379/0}.
 *
 * <p>Each store owns a Jedis connection pool. Share the store across the
 * application and {@link #close()} it at shutdown. Connection and command
 * failures propagate as Jedis exceptions.
 *
 * @see <a href="https://laravel.com/php/docs/13.x/redis">Laravel Redis configuration</a>
 */
public final class RedisStore implements AutoCloseable {
    private final JedisPooled client;

    /**
     * Creates a store with its own Redis connection pool.
     *
     * @param uri the Redis server URI, including any credentials and database index
     */
    public RedisStore(URI uri) {
        this.client = new JedisPooled(uri);
    }

    /**
     * Creates a store from the required {@code REDIS_URL} setting.
     * URL parsing failures identify the variable without exposing its value.
     *
     * @param environment the source of the connection setting
     * @return a store to share and close at application shutdown
     * @throws IllegalArgumentException if {@code REDIS_URL} is missing, blank, or invalid
     */
    public static RedisStore from(Environment environment) {
        return new RedisStore(environment.required("REDIS_URL", RedisStore::parseUri));
    }

    /**
     * Reads a string value.
     *
     * @param key the Redis key
     * @return the string value, or empty if the key is missing or expired
     */
    public Optional<String> get(String key) {
        return Optional.ofNullable(client.get(key));
    }

    /**
     * Writes a persistent string value and clears any previous expiration.
     *
     * @param key the Redis key
     * @param value the string to store
     */
    public void set(String key, String value) {
        client.set(key, value);
    }

    /**
     * Writes a string value and sets its expiration atomically, replacing any previous expiration.
     *
     * @param key the Redis key
     * @param value the string to store
     * @param ttl the lifetime, truncated to whole milliseconds
     * @throws IllegalArgumentException if the lifetime is less than one millisecond
     * @throws ArithmeticException if the lifetime overflows milliseconds
     */
    public void set(String key, String value, Duration ttl) {
        long milliseconds = ttl.toMillis();
        if (milliseconds < 1) {
            throw new IllegalArgumentException("Redis TTL must be at least one millisecond");
        }
        client.set(key, value, SetParams.setParams().px(milliseconds));
    }

    /**
     * Deletes a Redis key.
     *
     * @param key the Redis key
     * @return whether a key was deleted
     */
    public boolean delete(String key) {
        return client.del(key) != 0;
    }

    /** Closes the owned connection pool. Redis data remains on the server. */
    @Override
    public void close() {
        client.close();
    }

    static URI parseUri(String value) {
        URI uri = URI.create(value);
        if (("redis".equals(uri.getScheme()) || "rediss".equals(uri.getScheme()))
                && uri.getHost() != null && uri.getPort() != 0 && uri.getPort() <= 65_535
                && (uri.getPath().isEmpty() || uri.getPath().matches("/[0-9]+"))) {
            if (!uri.getPath().isEmpty()) {
                Integer.parseInt(uri.getPath().substring(1));
            }
            return uri;
        }
        throw new IllegalArgumentException("Invalid Redis URL");
    }
}
