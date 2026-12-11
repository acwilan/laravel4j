package io.github.acwilan.laravel4j.database.search;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/** A derived text index whose hits identify records in the application's database. */
public interface SearchIndex {
    /** An indexable document with its identifier and searchable text. */
    record Document(String id, String text) {
        /** Validates the document identifier and text. */
        public Document {
            validateId(id);
            Objects.requireNonNull(text);
        }
    }

    /** One result page containing document IDs in index order. */
    record Page(List<String> ids, int number, int size, boolean hasNext) {
        /** Creates a page with an immutable list of result IDs. */
        public Page {
            ids = List.copyOf(ids);
        }
    }

    /** Adds or replaces a document. */
    void upsert(Document document) throws IOException, InterruptedException;

    /** Removes a document if it exists. */
    void delete(String id) throws IOException, InterruptedException;

    /** Returns ranked IDs for a one-based page. A blank query browses the index. */
    Page search(String query, int page, int size) throws IOException, InterruptedException;

    /** Checks that the identifier is valid for the search index. */
    static void validateId(String id) {
        if (!Objects.requireNonNull(id).matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Search IDs must contain only ASCII letters, digits, underscores or hyphens.");
        }
    }

    /** Validates search text and pagination arguments. */
    static void validatePage(String query, int page, int size) {
        Objects.requireNonNull(query);
        if (page < 1 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Search requires a positive page and a page size from 1 to 100.");
        }
    }
}
