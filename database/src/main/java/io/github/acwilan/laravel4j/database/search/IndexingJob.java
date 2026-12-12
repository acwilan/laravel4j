package io.github.acwilan.laravel4j.database.search;

import io.github.acwilan.laravel4j.database.queue.QueueWorker;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** Connects search index updates to queue jobs. */
public final class IndexingJob {
    private IndexingJob() {}

    /** Uses the job payload as the document ID and reloads the current record on each attempt. */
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
