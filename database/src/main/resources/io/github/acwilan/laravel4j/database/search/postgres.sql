CREATE TABLE laravel4j_search_documents (
    index_name text NOT NULL,
    document_id text NOT NULL,
    body text NOT NULL,
    keywords tsvector GENERATED ALWAYS AS (to_tsvector('english', body)) STORED,
    PRIMARY KEY (index_name, document_id)
);

CREATE INDEX laravel4j_search_keywords ON laravel4j_search_documents USING GIN (keywords);
