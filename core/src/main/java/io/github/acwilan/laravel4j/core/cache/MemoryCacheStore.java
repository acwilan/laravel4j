package io.github.acwilan.laravel4j.core.cache;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A thread-safe cache and lease store scoped to one instance.
 * Expiration uses a monotonic clock. Call {@link #purgeExpired()} to reclaim
 * expired entries and leases even when their keys are no longer used.
 */
public final class MemoryCacheStore implements CacheStore {
    private final ConcurrentHashMap<String, Entry<String>> values = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Entry<UUID>> locks = new ConcurrentHashMap<>();

    /** {@inheritDoc} */
    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(values.computeIfPresent(key, (ignored, entry) ->
                entry.expired() ? null : entry)).map(Entry::value);
    }

    /** {@inheritDoc} */
    @Override
    public void put(String key, String value, Duration ttl) {
        long millis = CacheStore.ttlMillis(ttl);
        values.compute(key, (ignored, current) -> expiring(Objects.requireNonNull(value), millis));
    }

    /** {@inheritDoc} */
    @Override
    public void forever(String key, String value) {
        values.put(key, new Entry<>(Objects.requireNonNull(value), 0, 0));
    }

    /** {@inheritDoc} */
    @Override
    public boolean add(String key, String value, Duration ttl) {
        return insert(values, key, Objects.requireNonNull(value), CacheStore.ttlMillis(ttl));
    }

    /** {@inheritDoc} */
    @Override
    public boolean forget(String key) {
        var removed = new AtomicBoolean();
        values.computeIfPresent(key, (ignored, entry) -> {
            removed.set(!entry.expired());
            return null;
        });
        return removed.get();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> tryLock(String name, Duration lease) {
        UUID owner = UUID.randomUUID();
        return insert(locks, name, owner, CacheStore.ttlMillis(lease)) ? Optional.of(owner) : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    public boolean releaseLock(String name, UUID owner) {
        Objects.requireNonNull(owner);
        var released = new AtomicBoolean();
        locks.computeIfPresent(name, (ignored, entry) -> {
            if (entry.expired()) {
                return null;
            }
            if (entry.value().equals(owner)) {
                released.set(true);
                return null;
            }
            return entry;
        });
        return released.get();
    }

    /** {@inheritDoc} */
    @Override
    public long increment(String key, Duration ttl, int ceiling) {
        long millis = CacheStore.ttlMillis(ttl);
        if (ceiling < 1) {
            throw new IllegalArgumentException("Counter ceiling must be positive.");
        }
        return Long.parseLong(values.compute(key, (ignored, current) -> {
            if (current == null || current.expired()) {
                return expiring("1", millis);
            }
            long count = Math.min((long) ceiling, Long.parseLong(current.value()) + 1);
            return new Entry<>(Long.toString(count), current.start(), current.ttlNanos());
        }).value());
    }

    /** Removes expired entries and leases, including keys that are no longer accessed. */
    public void purgeExpired() {
        values.entrySet().removeIf(entry -> entry.getValue().expired());
        locks.entrySet().removeIf(entry -> entry.getValue().expired());
    }

    private static <T> boolean insert(ConcurrentHashMap<String, Entry<T>> entries, String key, T value, long millis) {
        var inserted = new AtomicBoolean();
        entries.compute(key, (ignored, current) -> {
            if (current != null && !current.expired()) {
                return current;
            }
            inserted.set(true);
            return expiring(value, millis);
        });
        return inserted.get();
    }

    private static <T> Entry<T> expiring(T value, long millis) {
        return new Entry<>(value, System.nanoTime(), TimeUnit.MILLISECONDS.toNanos(millis));
    }

    /** A cached value and its expiration time. */
    private record Entry<T>(T value, long start, long ttlNanos) {
        private boolean expired() {
            return ttlNanos != 0 && System.nanoTime() - start >= ttlNanos;
        }
    }
}
