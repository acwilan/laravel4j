package io.github.acwilan.laravel4j.database.search;

import org.jooq.DSLContext;

import java.util.Objects;

/**
 * A full-text index backed by {@code laravel4j_search_documents}.
 * Apply the bundled PostgreSQL search schema before use. Searches use English
 * plain-text terms and sort by descending rank with document ID as a tie-breaker.
 * Blank queries browse in document ID order.
 */
public final class PostgresSearchIndex implements SearchIndex {
    private final DSLContext sql;
    private final String index;

    /**
     * Creates an index backed by the supplied, caller-managed context. A
     * transaction-scoped context binds index writes to the caller's transaction.
     *
     * @param sql PostgreSQL context
     * @param index logical index name, subject to {@link SearchIndex#validateId(String)}
     */
    public PostgresSearchIndex(DSLContext sql, String index) {
        this.sql = Objects.requireNonNull(sql);
        SearchIndex.validateId(index);
        this.index = index;
    }

    /** {@inheritDoc} */
    @Override
    public void upsert(Document document) {
        sql.execute("""
                INSERT INTO laravel4j_search_documents (index_name, document_id, body)
                VALUES (?, ?, ?)
                ON CONFLICT (index_name, document_id) DO UPDATE SET body = EXCLUDED.body
                """, index, document.id(), document.text());
    }

    /** {@inheritDoc} */
    @Override
    public void delete(String id) {
        SearchIndex.validateId(id);
        sql.execute("DELETE FROM laravel4j_search_documents WHERE index_name = ? AND document_id = ?", index, id);
    }

    /** {@inheritDoc} */
    @Override
    public Page search(String query, int page, int size) {
        SearchIndex.validatePage(query, page, size);
        long offset = (page - 1L) * size;
        var ids = query.isBlank()
                ? sql.fetch("""
                        SELECT document_id FROM laravel4j_search_documents
                        WHERE index_name = ? ORDER BY document_id LIMIT ? OFFSET ?
                        """, index, size + 1, offset)
                : sql.fetch("""
                        SELECT document_id FROM laravel4j_search_documents,
                            plainto_tsquery('english', ?) AS terms
                        WHERE index_name = ? AND keywords @@ terms
                        ORDER BY ts_rank(keywords, terms) DESC, document_id
                        LIMIT ? OFFSET ?
                        """, query, index, size + 1, offset);
        var values = ids.getValues("document_id", String.class);
        return new Page(values.subList(0, Math.min(size, values.size())), page, size, values.size() > size);
    }
}
