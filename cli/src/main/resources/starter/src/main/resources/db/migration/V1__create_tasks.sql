CREATE TABLE tasks (
    id uuid PRIMARY KEY,
    title varchar(200) NOT NULL,
    completed boolean NOT NULL
);
