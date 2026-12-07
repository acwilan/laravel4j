CREATE TABLE laravel4j_users (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email text NOT NULL UNIQUE,
    password_hash text NOT NULL,
    session_version bigint NOT NULL DEFAULT 0,
    email_verified_at timestamptz
);
CREATE TABLE laravel4j_account_links (
    digest bytea PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES laravel4j_users (id) ON DELETE CASCADE,
    purpose text NOT NULL CHECK (purpose IN ('reset', 'verify')),
    session_version bigint NOT NULL,
    expires_at timestamptz NOT NULL,
    UNIQUE (user_id, purpose)
);
