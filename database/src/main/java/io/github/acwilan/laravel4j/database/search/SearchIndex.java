package io.github.acwilan.laravel4j.database.search;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/** A derived text index whose hits identify records in the application's database. */
public interface SearchIndex {
    /**
     * An indexable document.
     *
     * @param id stable identifier containing ASCII letters, digits, underscores, or hyphens
     * @param text searchable text
     */
    record Document(String id, String text) {
        /**
         * Creates a document after validating its ID.
         *
         * @param id stable document identifier
         * @param text non-null searchable text
         * @throws IllegalArgumentException if the identifier is invalid
         */
        public Document {
            validateId(id);
            Objects.requireNonNull(text);
        }
    }

    /**
     * One result page containing document IDs in index order.
     *
     * @param ids immutable list of IDs in result order
     * @param number one-based page number
     * @param size requested page size
     * @param hasNext whether a subsequent page is available
     */
    record Page(List<String> ids, int number, int size, boolean hasNext) {
        /**
         * Creates a page with an immutable copy of the result IDs.
         *
         * @param ids IDs in result order
         * @param number one-based page number
         * @param size requested page size
         * @param hasNext whether a subsequent page is available
         */
        public Page {
            ids = List.copyOf(ids);
        }
    }

    /**
     * Adds or replaces a document by ID.
     *
     * @param document document to index
     * @throws IOException if the backend request or indexing task fails
     * @throws InterruptedException if interrupted while waiting for the backend
     */
    void upsert(Document document) throws IOException, InterruptedException;

    /**
     * Removes a document if it exists.
     *
     * @param id document identifier
     * @throws IOException if the backend request or deletion task fails
     * @throws InterruptedException if interrupted while waiting for the backend
     */
    void delete(String id) throws IOException, InterruptedException;

    /**
     * Searches the index, or browses it when the query is blank.
     *
     * @param query search text
     * @param page one-based page number
     * @param size page size from 1 to 100
     * @return IDs in backend result order and pagination metadata
     * @throws IOException if the backend request fails or its response is invalid
     * @throws InterruptedException if interrupted while waiting for the backend
     */
    Page search(String query, int page, int size) throws IOException, InterruptedException;

    /**
     * Checks the identifier against the shared search ID format.
     *
     * @param id identifier to validate
     * @throws IllegalArgumentException if the ID is empty or contains characters other than ASCII
     * letters, digits, underscores, or hyphens
     * @throws NullPointerException if the ID is null
     */
    static void validateId(String id) {
        if (!Objects.requireNonNull(id).matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Search IDs must contain only ASCII letters, digits, underscores or hyphens.");
        }
    }

    /**
     * Checks the supported pagination range and requires a non-null query.
     *
     * @param query search text
     * @param page one-based page number
     * @param size page size from 1 to 100
     * @throws IllegalArgumentException if the page or size is outside the supported range
     * @throws NullPointerException if the query is null
     */
    static void validatePage(String query, int page, int size) {
        Objects.requireNonNull(query);
        if (page < 1 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Search requires a positive page and a page size from 1 to 100.");
        }
    }
}
