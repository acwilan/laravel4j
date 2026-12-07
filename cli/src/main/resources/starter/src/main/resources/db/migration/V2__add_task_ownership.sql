CREATE TABLE laravel4j_users (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email text NOT NULL UNIQUE,
    password_hash text NOT NULL
);

ALTER TABLE tasks ADD COLUMN owner_id bigint REFERENCES laravel4j_users (id);
CREATE INDEX tasks_owner_id_idx ON tasks (owner_id);
