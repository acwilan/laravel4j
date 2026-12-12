package io.github.acwilan.laravel4j.database.search;

import org.jooq.DSLContext;

import java.util.Objects;

/** A full-text index backed by an application-managed PostgreSQL table. */
public final class PostgresSearchIndex implements SearchIndex {
    private final DSLContext sql;
    private final String index;

    /** Opens the named search index using PostgreSQL. */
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
