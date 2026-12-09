package io.github.acwilan.laravel4j.core.cache;

import java.time.Duration;

/** A cache that supports atomic, expiring counters. */
public interface CounterCacheStore extends CacheStore {
    /**
     * Counts a hit, starting a missing or expired counter at one. Live counters
     * retain their original expiry and stop increasing at the ceiling. Reserve
     * the key for counter operations and use the same ceiling across callers.
     */
    long increment(String key, Duration ttl, int ceiling);
}
