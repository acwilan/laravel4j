CREATE TABLE IF NOT EXISTS laravel4j_cache (
    namespace text NOT NULL,
    cache_key text NOT NULL,
    value text NOT NULL,
    expires_at timestamptz,
    PRIMARY KEY (namespace, cache_key)
);

CREATE TABLE IF NOT EXISTS laravel4j_cache_locks (
    namespace text NOT NULL,
    lock_name text NOT NULL,
    owner uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (namespace, lock_name)
);
