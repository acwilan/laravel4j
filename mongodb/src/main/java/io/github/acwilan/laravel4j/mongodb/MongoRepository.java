package io.github.acwilan.laravel4j.mongodb;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.util.Objects;
import java.util.Optional;

import static com.mongodb.client.model.Filters.eq;

/**
 * Inserts, reads, replaces, and deletes documents in one collection by BSON
 * {@link ObjectId}. The repository assigns the identifier on insert and
 * preserves it on replacement. It shares its client with the creating
 * {@link MongoDocuments} instance and is usable while that instance is open.
 *
 * <p>MongoDB driver and mapper exceptions propagate to the caller.
 *
 * @param <T> the application model type
 */
public final class MongoRepository<T> {
    private final MongoCollection<Document> collection;
    private final DocumentMapper<T> mapper;

    MongoRepository(MongoCollection<Document> collection, DocumentMapper<T> mapper) {
        this.collection = collection;
        this.mapper = Objects.requireNonNull(mapper);
    }

    /**
     * Inserts a mapped model with a fresh {@code ObjectId}.
     *
     * @param model the model to insert
     * @return the generated ID after the write is acknowledged
     */
    public ObjectId insert(T model) {
        ObjectId id = new ObjectId();
        collection.insertOne(document(id, model));
        return id;
    }

    /**
     * Looks up a document by ID and maps the stored document.
     *
     * @param id the non-null document ID
     * @return the mapped model, or empty if absent
     */
    public Optional<T> find(ObjectId id) {
        var document = collection.find(eq("_id", Objects.requireNonNull(id))).first();
        return Optional.ofNullable(document).map(mapper::read);
    }

    /**
     * Replaces the full document for an existing ID, preserving the ID.
     * Fields omitted by the mapper are removed.
     *
     * @param id the non-null document ID to match and preserve
     * @param model the replacement model
     * @return whether a document matched, including when its contents were already identical
     */
    public boolean replace(ObjectId id, T model) {
        Objects.requireNonNull(id);
        return collection.replaceOne(eq("_id", id), document(id, model)).getMatchedCount() != 0;
    }

    /**
     * Deletes a document by ID.
     *
     * @param id the non-null document ID
     * @return whether a document was deleted
     */
    public boolean delete(ObjectId id) {
        return collection.deleteOne(eq("_id", Objects.requireNonNull(id))).getDeletedCount() != 0;
    }

    private Document document(ObjectId id, T model) {
        return new Document(mapper.write(model)).append("_id", id);
    }
}
