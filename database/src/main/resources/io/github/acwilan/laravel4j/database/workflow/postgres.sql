CREATE TABLE laravel4j_workflows (
    id uuid PRIMARY KEY,
    workflow_type text NOT NULL,
    input text NOT NULL,
    state text NOT NULL,
    completed_steps integer NOT NULL DEFAULT 0,
    step_count integer NOT NULL CHECK (step_count > 0),
    job_id uuid UNIQUE,
    max_attempts integer NOT NULL CHECK (max_attempts > 0),
    backoff_ms bigint NOT NULL CHECK (backoff_ms >= 0),
    CHECK (completed_steps BETWEEN 0 AND step_count),
    CHECK (completed_steps < step_count OR job_id IS NULL)
);
