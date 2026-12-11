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
    /** Returns the cached value if it exists and has not expired. */
    Optional<String> get(String key);

    /** Stores a value for the given duration. */
    void put(String key, String value, Duration ttl);

    /** Stores a value without an expiration time. */
    void forever(String key, String value);

    /** Inserts the value atomically when the key is missing or expired. */
    boolean add(String key, String value, Duration ttl);

    /** Removes a value, returning whether a live value was removed. */
    boolean forget(String key);

    /** Attempts acquisition once and returns a fresh owner token on success. */
    Optional<UUID> tryLock(String name, Duration lease);

    /** Releases a live lease only if its token matches. */
    boolean releaseLock(String name, UUID owner);

    /**
     * Atomically counts a hit, starting a missing or expired counter at one. Live
     * counters retain their original expiry and stop increasing at the ceiling.
     * Reserve the key for counter operations and use the same ceiling across callers.
     *
     * @throws UnsupportedOperationException if the store does not support counters
     */
    default long increment(String key, Duration ttl, int ceiling) {
        throw new UnsupportedOperationException("This cache store does not support atomic counters.");
    }

    /** Validates the TTL and converts it to milliseconds. */
    static long ttlMillis(Duration ttl) {
        long millis = ttl.toMillis();
        if (millis < 1) {
            throw new IllegalArgumentException("Cache duration must be at least one millisecond.");
        }
        return millis;
    }
}
