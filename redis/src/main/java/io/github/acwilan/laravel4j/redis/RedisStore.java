package io.github.acwilan.laravel4j.redis;

import io.github.acwilan.laravel4j.core.Environment;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.params.SetParams;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/** Pooled, synchronous Redis access for string keys and values. */
public final class RedisStore implements AutoCloseable {
    private final JedisPooled client;

    /** Opens a Redis connection using the supplied URI. */
    public RedisStore(URI uri) {
        this.client = new JedisPooled(uri);
    }

    /** Loads the Redis connection from the application environment. */
    public static RedisStore from(Environment environment) {
        return new RedisStore(environment.required("REDIS_URL", RedisStore::parseUri));
    }

    /** Returns the string value for a key if present. */
    public Optional<String> get(String key) {
        return Optional.ofNullable(client.get(key));
    }

    /** Sets the string value for a key. */
    public void set(String key, String value) {
        client.set(key, value);
    }

    /** Sets the value and expiry atomically. The TTL must be at least one millisecond. */
    public void set(String key, String value, Duration ttl) {
        long milliseconds = ttl.toMillis();
        if (milliseconds < 1) {
            throw new IllegalArgumentException("Redis TTL must be at least one millisecond");
        }
        client.set(key, value, SetParams.setParams().px(milliseconds));
    }

    /** Deletes a key and reports whether it existed. */
    public boolean delete(String key) {
        return client.del(key) != 0;
    }

    /** Closes the Redis connection. */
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
