package io.github.acwilan.laravel4j.database.search;

import io.github.acwilan.laravel4j.database.queue.QueueWorker;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Builds queue handlers that reconcile a derived {@link SearchIndex} against
 * the application record as it exists when each attempt runs.
 */
public final class IndexingJob {
    private IndexingJob() {}

    /**
     * Uses the job payload as the document ID. Each attempt reloads the record,
     * upserts it if present, and deletes the indexed document if it is absent.
     * An ID mismatch or index update failure propagates to the worker.
     *
     * @param index destination search index
     * @param source function that looks up the current document by ID
     * @return a handler to register for the application's indexing job type
     */
    public static QueueWorker.Handler handler(SearchIndex index,
                                              Function<String, Optional<SearchIndex.Document>> source) {
        Objects.requireNonNull(index);
        Objects.requireNonNull(source);
        return job -> {
            String id = job.payload();
            SearchIndex.validateId(id);
            var document = source.apply(id);
            if (document.isEmpty()) {
                index.delete(id);
                return;
            }
            var current = document.orElseThrow();
            if (!id.equals(current.id())) {
                throw new IllegalArgumentException("Search document ID must match the job payload.");
            }
            index.upsert(current);
        };
    }
}
