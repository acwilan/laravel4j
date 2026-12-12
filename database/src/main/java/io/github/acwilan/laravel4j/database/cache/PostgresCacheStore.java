package io.github.acwilan.laravel4j.database.cache;

import io.github.acwilan.laravel4j.core.cache.CacheStore;
import org.jooq.DSLContext;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A shared cache backed by the PostgreSQL tables {@code laravel4j_cache}
 * and {@code laravel4j_cache_locks}. Apply the bundled cache schema before use.
 * Expiry uses the database clock. Conditional inserts and lease acquisition
 * use atomic upserts within the namespace. Lock release requires the current,
 * unexpired owner's token. Applications sharing values or leases should use
 * an autocommit context targeting the same database, schema, and namespace.
 */
public final class PostgresCacheStore implements CacheStore {
    private final DSLContext sql;
    private final String namespace;

    /**
     * Creates a cache using a caller-managed PostgreSQL context.
     *
     * @param sql context for cache and lock queries
     * @param namespace partition shared by clients using the same cache keys and lock names
     */
    public PostgresCacheStore(DSLContext sql, String namespace) {
        this.sql = Objects.requireNonNull(sql);
        this.namespace = Objects.requireNonNull(namespace);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<String> get(String key) {
        return sql.fetchOptional("""
                SELECT value FROM laravel4j_cache WHERE namespace = ? AND cache_key = ?
                AND (expires_at IS NULL OR expires_at > clock_timestamp())
                """, namespace, Objects.requireNonNull(key)).map(row -> row.get("value", String.class));
    }

    /** {@inheritDoc} */
    @Override
    public void put(String key, String value, Duration ttl) {
        write(key, value, CacheStore.ttlMillis(ttl));
    }

    /** {@inheritDoc} */
    @Override
    public void forever(String key, String value) {
        write(key, value, null);
    }

    /** {@inheritDoc} */
    @Override
    public boolean add(String key, String value, Duration ttl) {
        long millis = CacheStore.ttlMillis(ttl);
        return sql.execute("""
                INSERT INTO laravel4j_cache (namespace, cache_key, value, expires_at)
                VALUES (?, ?, ?, clock_timestamp() + (? * INTERVAL '1 millisecond'))
                ON CONFLICT (namespace, cache_key) DO UPDATE
                SET value = EXCLUDED.value, expires_at = clock_timestamp() + (? * INTERVAL '1 millisecond')
                WHERE laravel4j_cache.expires_at <= clock_timestamp()
                """, namespace, Objects.requireNonNull(key), Objects.requireNonNull(value), millis, millis) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public boolean forget(String key) {
        return sql.execute("""
                DELETE FROM laravel4j_cache WHERE namespace = ? AND cache_key = ?
                AND (expires_at IS NULL OR expires_at > clock_timestamp())
                """, namespace, Objects.requireNonNull(key)) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> tryLock(String name, Duration lease) {
        UUID owner = UUID.randomUUID();
        long millis = CacheStore.ttlMillis(lease);
        int acquired = sql.execute("""
                INSERT INTO laravel4j_cache_locks (namespace, lock_name, owner, expires_at)
                VALUES (?, ?, ?, clock_timestamp() + (? * INTERVAL '1 millisecond'))
                ON CONFLICT (namespace, lock_name) DO UPDATE
                SET owner = EXCLUDED.owner, expires_at = clock_timestamp() + (? * INTERVAL '1 millisecond')
                WHERE laravel4j_cache_locks.expires_at <= clock_timestamp()
                """, namespace, Objects.requireNonNull(name), owner, millis, millis);
        return acquired == 1 ? Optional.of(owner) : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    public boolean releaseLock(String name, UUID owner) {
        return sql.execute("""
                DELETE FROM laravel4j_cache_locks WHERE namespace = ? AND lock_name = ?
                AND owner = ? AND expires_at > clock_timestamp()
                """, namespace, Objects.requireNonNull(name), Objects.requireNonNull(owner)) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public long increment(String key, Duration ttl, int ceiling) {
        long millis = CacheStore.ttlMillis(ttl);
        if (ceiling < 1) {
            throw new IllegalArgumentException("Counter ceiling must be positive.");
        }
        return sql.fetchSingle("""
                INSERT INTO laravel4j_cache (namespace, cache_key, value, expires_at)
                VALUES (?, ?, '1', clock_timestamp() + (? * INTERVAL '1 millisecond'))
                ON CONFLICT (namespace, cache_key) DO UPDATE
                SET value = CASE WHEN laravel4j_cache.expires_at <= statement_timestamp() THEN '1'
                                 ELSE LEAST(laravel4j_cache.value::bigint + 1, ?)::text END,
                    expires_at = CASE WHEN laravel4j_cache.expires_at <= statement_timestamp()
                                      THEN clock_timestamp() + (? * INTERVAL '1 millisecond')
                                      ELSE laravel4j_cache.expires_at END
                RETURNING value
                """, namespace, Objects.requireNonNull(key), millis, ceiling, millis).get("value", Long.class);
    }

    private void write(String key, String value, Long millis) {
        sql.execute("""
                INSERT INTO laravel4j_cache (namespace, cache_key, value, expires_at)
                VALUES (?, ?, ?, clock_timestamp() + (CAST(? AS bigint) * INTERVAL '1 millisecond'))
                ON CONFLICT (namespace, cache_key) DO UPDATE
                SET value = EXCLUDED.value,
                    expires_at = clock_timestamp() + (CAST(? AS bigint) * INTERVAL '1 millisecond')
                """, namespace, Objects.requireNonNull(key), Objects.requireNonNull(value), millis, millis);
    }
}
