package io.github.acwilan.laravel4j.mongodb;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.util.Objects;
import java.util.Optional;

import static com.mongodb.client.model.Filters.eq;

/** CRUD for a collection whose documents use BSON ObjectId identifiers. */
public final class MongoRepository<T> {
    private final MongoCollection<Document> collection;
    private final DocumentMapper<T> mapper;

    MongoRepository(MongoCollection<Document> collection, DocumentMapper<T> mapper) {
        this.collection = collection;
        this.mapper = Objects.requireNonNull(mapper);
    }

    /** Inserts a model and returns its generated document ID. */
    public ObjectId insert(T model) {
        ObjectId id = new ObjectId();
        collection.insertOne(document(id, model));
        return id;
    }

    /** Finds a model by its document ID. */
    public Optional<T> find(ObjectId id) {
        var document = collection.find(eq("_id", Objects.requireNonNull(id))).first();
        return Optional.ofNullable(document).map(mapper::read);
    }

    /** Replaces an existing document, preserving its ID. Returns false when the ID is absent. */
    public boolean replace(ObjectId id, T model) {
        Objects.requireNonNull(id);
        return collection.replaceOne(eq("_id", id), document(id, model)).getMatchedCount() != 0;
    }

    /** Deletes a document and reports whether it was found. */
    public boolean delete(ObjectId id) {
        return collection.deleteOne(eq("_id", Objects.requireNonNull(id))).getDeletedCount() != 0;
    }

    private Document document(ObjectId id, T model) {
        return new Document(mapper.write(model)).append("_id", id);
    }
}
