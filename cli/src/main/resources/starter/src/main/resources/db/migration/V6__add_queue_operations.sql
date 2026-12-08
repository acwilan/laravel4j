ALTER TABLE laravel4j_jobs ADD COLUMN lease_token uuid;

ALTER TABLE laravel4j_failed_jobs
    ADD COLUMN max_attempts integer NOT NULL DEFAULT 1 CHECK (max_attempts > 0),
    ADD COLUMN backoff_ms bigint NOT NULL DEFAULT 0 CHECK (backoff_ms >= 0);
UPDATE laravel4j_failed_jobs SET max_attempts = GREATEST(attempts, 1);
ALTER TABLE laravel4j_failed_jobs
    ALTER COLUMN max_attempts DROP DEFAULT,
    ALTER COLUMN backoff_ms DROP DEFAULT;

CREATE TABLE laravel4j_sqs_failures (
    queue_url text NOT NULL,
    message_id text NOT NULL,
    id uuid NOT NULL,
    job_type text NOT NULL,
    payload text NOT NULL,
    max_attempts integer NOT NULL,
    backoff_ms bigint NOT NULL,
    error text NOT NULL,
    failed_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    retried_at timestamptz,
    PRIMARY KEY (queue_url, message_id)
);
CREATE INDEX laravel4j_sqs_failures_open ON laravel4j_sqs_failures (queue_url, failed_at DESC, message_id)
    WHERE retried_at IS NULL;
CREATE UNIQUE INDEX laravel4j_sqs_failures_by_id ON laravel4j_sqs_failures (queue_url, id)
    WHERE retried_at IS NULL;
