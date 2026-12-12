package io.github.acwilan.laravel4j.mongodb;

import org.bson.Document;

/**
 * Maps an application model to and from BSON for a {@link MongoRepository}.
 * The repository controls the BSON {@code _id} on writes and passes the
 * stored {@code _id} to the read mapper.
 *
 * @param <T> the application model type
 */
public interface DocumentMapper<T> {
    /**
     * Maps model fields to BSON. The repository copies the returned document
     * and sets its {@code _id} before writing.
     *
     * @param model the model to write
     * @return a non-null document representing the model
     */
    Document write(T model);

    /**
     * Reconstructs an application model from a stored BSON document.
     *
     * @param document the stored document, including its {@code _id}
     * @return the mapped model
     */
    T read(Document document);
}
