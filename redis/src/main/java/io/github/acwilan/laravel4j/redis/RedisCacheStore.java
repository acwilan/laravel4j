package io.github.acwilan.laravel4j.redis;

import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.core.cache.CacheStore;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.params.SetParams;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A shared string cache backed by a standalone Redis server. Supports persistent
 * and expiring entries, atomic insertion, owner-token lock leases, and atomic
 * counters that retain their original expiry. Cache values and lock leases
 * occupy separate key spaces within a namespace.
 *
 * <p>Workers sharing a cache use the same namespace and Redis database.
 * Use {@link #from(Environment, String)} to read {@code REDIS_URL}, with the
 * same URI format as {@link RedisStore}. Each cache owns a Jedis pool and
 * should be closed at application shutdown. Connection and command failures
 * propagate as Jedis exceptions.
 *
 * @see CacheStore
 */
public final class RedisCacheStore implements CacheStore, AutoCloseable {
    private static final String RELEASE_LOCK = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """;

    private static final String INCREMENT = """
            local count = redis.call('GET', KEYS[1])
            if not count then
                redis.call('SET', KEYS[1], '1', 'PX', ARGV[1])
                return 1
            end
            if tonumber(count) >= tonumber(ARGV[2]) then
                return tonumber(count)
            end
            return redis.call('INCR', KEYS[1])
            """;

    private final JedisPooled client;
    private final String prefix;

    /**
     * Creates a cache that owns its Redis connection pool.
     *
     * @param uri the Redis server URI, including any credentials and database index
     * @param namespace the non-null namespace shared by cooperating cache clients
     */
    public RedisCacheStore(URI uri, String namespace) {
        Objects.requireNonNull(namespace);
        prefix = "laravel4j:cache:" + namespace.length() + ":" + namespace + ":";
        client = new JedisPooled(uri);
    }

    /**
     * Creates a cache from the required {@code REDIS_URL} setting.
     *
     * @param environment the source of the connection setting
     * @param namespace the non-null namespace shared by cooperating cache clients
     * @return a cache to share and close at application shutdown
     * @throws IllegalArgumentException if {@code REDIS_URL} is missing, blank, or invalid
     */
    public static RedisCacheStore from(Environment environment, String namespace) {
        return new RedisCacheStore(environment.required("REDIS_URL", RedisStore::parseUri), namespace);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(client.get(valueKey(key)));
    }

    /** {@inheritDoc} */
    @Override
    public void put(String key, String value, Duration ttl) {
        client.set(valueKey(key), Objects.requireNonNull(value), SetParams.setParams().px(CacheStore.ttlMillis(ttl)));
    }

    /** {@inheritDoc} */
    @Override
    public void forever(String key, String value) {
        client.set(valueKey(key), Objects.requireNonNull(value));
    }

    /** {@inheritDoc} */
    @Override
    public boolean add(String key, String value, Duration ttl) {
        return setIfAbsent(valueKey(key), Objects.requireNonNull(value), ttl);
    }

    /** {@inheritDoc} */
    @Override
    public boolean forget(String key) {
        return client.del(valueKey(key)) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> tryLock(String name, Duration lease) {
        UUID owner = UUID.randomUUID();
        return setIfAbsent(lockKey(name), owner.toString(), lease) ? Optional.of(owner) : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    public boolean releaseLock(String name, UUID owner) {
        return Long.valueOf(1).equals(client.eval(RELEASE_LOCK, List.of(lockKey(name)), List.of(owner.toString())));
    }

    /**
     * Atomically increments a Redis counter. A newly initialized counter expires
     * after the supplied duration. Existing counters retain their original expiry.
     *
     * @param key the cache key reserved for counter operations
     * @param ttl the lifetime of a newly initialized counter
     * @param ceiling the positive maximum count, shared by all callers of this counter
     * @return the count after the operation
     * @throws IllegalArgumentException if the ceiling is below one or the TTL is below one millisecond
     * @throws ArithmeticException if the TTL overflows milliseconds
     */
    @Override
    public long increment(String key, Duration ttl, int ceiling) {
        long millis = CacheStore.ttlMillis(ttl);
        if (ceiling < 1) {
            throw new IllegalArgumentException("Counter ceiling must be positive.");
        }
        return (long) client.eval(INCREMENT, List.of(valueKey(key)),
                List.of(Long.toString(millis), Integer.toString(ceiling)));
    }

    /** Closes the owned connection pool. Redis data remains on the server. */
    @Override
    public void close() {
        client.close();
    }

    private boolean setIfAbsent(String key, String value, Duration ttl) {
        return "OK".equals(client.set(key, value, SetParams.setParams().nx().px(CacheStore.ttlMillis(ttl))));
    }

    private String valueKey(String key) {
        return prefix + "value:" + Objects.requireNonNull(key);
    }

    private String lockKey(String name) {
        return prefix + "lock:" + Objects.requireNonNull(name);
    }
}
