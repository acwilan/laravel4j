package io.github.acwilan.laravel4j.core.cache;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * A string cache with atomic insertion and named lock leases. Cache keys and lock names
 * occupy separate key spaces. Keys and values must be non-null text without NUL characters.
 * Durations are truncated to whole milliseconds and must be at least one millisecond.
 */
public interface CacheStore {
    /**
     * Looks up a live value.
     *
     * @param key the cache key
     * @return the value, or empty if missing or expired
     */
    Optional<String> get(String key);

    /**
     * Stores a value for the given duration, replacing any previous value and expiration.
     *
     * @param key the cache key
     * @param value the value to store
     * @param ttl the lifetime of the new value
     */
    void put(String key, String value, Duration ttl);

    /**
     * Stores a value without expiration, replacing any previous value and expiration.
     *
     * @param key the cache key
     * @param value the value to store
     */
    void forever(String key, String value);

    /**
     * Inserts the value atomically when the key is missing or expired.
     *
     * @param key the cache key
     * @param value the value to insert
     * @param ttl the lifetime of the inserted value
     * @return whether the value was inserted
     */
    boolean add(String key, String value, Duration ttl);

    /**
     * Removes a cached value.
     *
     * @param key the cache key
     * @return whether a live value was removed
     */
    boolean forget(String key);

    /**
     * Attempts to acquire a lease once. After expiration, another caller can acquire it.
     *
     * @param name the lock name
     * @param lease the lifetime of the lock
     * @return a fresh owner token on success, or empty if a live lease is held
     */
    Optional<UUID> tryLock(String name, Duration lease);

    /**
     * Releases a live lease only if its token matches. An expired owner cannot release a successor's lease.
     *
     * @param name the lock name
     * @param owner the token returned by acquisition
     * @return whether the lease was released
     */
    boolean releaseLock(String name, UUID owner);

    /**
     * Atomically counts a hit, starting a missing or expired counter at one. Live
     * counters retain their original expiry and stop increasing at the ceiling.
     * Reserve the key for counter operations and use the same ceiling across callers.
     *
     * @param key the reserved counter key
     * @param ttl the lifetime of a newly initialized counter
     * @param ceiling the positive maximum count
     * @return the count after the operation
     * @throws UnsupportedOperationException if the store does not support counters
     */
    default long increment(String key, Duration ttl, int ceiling) {
        throw new UnsupportedOperationException("This cache store does not support atomic counters.");
    }

    /**
     * Validates the TTL and converts it to milliseconds.
     *
     * @param ttl the duration to convert
     * @return the duration truncated to whole milliseconds
     * @throws IllegalArgumentException if the result is less than one millisecond
     * @throws ArithmeticException if the duration overflows milliseconds
     */
    static long ttlMillis(Duration ttl) {
        long millis = ttl.toMillis();
        if (millis < 1) {
            throw new IllegalArgumentException("Cache duration must be at least one millisecond.");
        }
        return millis;
    }
}
