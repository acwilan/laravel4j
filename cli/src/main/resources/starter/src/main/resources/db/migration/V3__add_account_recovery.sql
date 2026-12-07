ALTER TABLE laravel4j_users
    ADD COLUMN session_version bigint NOT NULL DEFAULT 0,
    ADD COLUMN email_verified_at timestamptz;

CREATE TABLE laravel4j_account_links (
    digest bytea PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES laravel4j_users (id) ON DELETE CASCADE,
    purpose text NOT NULL CHECK (purpose IN ('reset', 'verify')),
    session_version bigint NOT NULL,
    expires_at timestamptz NOT NULL,
    UNIQUE (user_id, purpose)
);
