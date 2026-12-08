CREATE TABLE task_creations (
    task_id uuid PRIMARY KEY REFERENCES tasks (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
