CREATE TABLE laravel4j_jobs (
    id uuid PRIMARY KEY,
    job_type text NOT NULL,
    payload text NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    max_attempts integer NOT NULL CHECK (max_attempts > 0),
    backoff_ms bigint NOT NULL CHECK (backoff_ms >= 0),
    available_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    CHECK (attempts BETWEEN 0 AND max_attempts)
);

CREATE INDEX laravel4j_jobs_ready ON laravel4j_jobs (available_at, id)
    WHERE attempts < max_attempts;
CREATE INDEX laravel4j_jobs_exhausted ON laravel4j_jobs (available_at, id)
    WHERE attempts = max_attempts;

CREATE TABLE laravel4j_failed_jobs (
    id uuid PRIMARY KEY,
    job_type text NOT NULL,
    payload text NOT NULL,
    attempts integer NOT NULL,
    error text NOT NULL,
    failed_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
