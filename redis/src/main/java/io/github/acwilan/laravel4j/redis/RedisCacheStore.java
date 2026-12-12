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

/** A shared cache backed by a standalone Redis server. */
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

    /** Creates a Redis cache in the given namespace. */
    public RedisCacheStore(URI uri, String namespace) {
        Objects.requireNonNull(namespace);
        prefix = "laravel4j:cache:" + namespace.length() + ":" + namespace + ":";
        client = new JedisPooled(uri);
    }

    /** Loads the Redis connection from the application environment. */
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

    /** {@inheritDoc} */
    @Override
    public long increment(String key, Duration ttl, int ceiling) {
        long millis = CacheStore.ttlMillis(ttl);
        if (ceiling < 1) {
            throw new IllegalArgumentException("Counter ceiling must be positive.");
        }
        return (long) client.eval(INCREMENT, List.of(valueKey(key)),
                List.of(Long.toString(millis), Integer.toString(ceiling)));
    }

    /** Closes the Redis cache connection. */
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
