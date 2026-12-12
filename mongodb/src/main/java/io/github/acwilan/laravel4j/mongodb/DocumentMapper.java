package io.github.acwilan.laravel4j.mongodb;

import org.bson.Document;

/** Maps an application document model to and from BSON. The repository owns the _id field. */
public interface DocumentMapper<T> {
    /** Maps an application model to a BSON document. */
    Document write(T model);

    /** Reconstructs an application model from a BSON document. */
    T read(Document document);
}
