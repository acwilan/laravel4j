CREATE TABLE laravel4j_api_tokens (
    id uuid PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES laravel4j_users (id) ON DELETE CASCADE,
    digest bytea NOT NULL UNIQUE,
    scopes text[] NOT NULL CHECK (cardinality(scopes) > 0)
);

CREATE INDEX laravel4j_api_tokens_user_id_idx ON laravel4j_api_tokens (user_id);

CREATE TABLE laravel4j_oauth_identities (
    provider text NOT NULL,
    subject text NOT NULL,
    user_id bigint NOT NULL REFERENCES laravel4j_users (id) ON DELETE CASCADE,
    PRIMARY KEY (provider, subject),
    UNIQUE (user_id, provider)
);

CREATE TABLE laravel4j_oauth_attempts (
    session_id text NOT NULL,
    provider text NOT NULL,
    digest bytea NOT NULL,
    verifier text NOT NULL,
    user_id bigint REFERENCES laravel4j_users (id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (session_id, provider)
);

CREATE INDEX laravel4j_oauth_attempts_expires_at_idx ON laravel4j_oauth_attempts (expires_at);
