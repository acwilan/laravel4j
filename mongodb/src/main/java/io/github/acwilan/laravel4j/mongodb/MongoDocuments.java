package io.github.acwilan.laravel4j.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoNamespace;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import io.github.acwilan.laravel4j.core.Environment;

import java.util.Objects;

/** Owns a shared MongoDB client and exposes repositories for one database. */
public final class MongoDocuments implements AutoCloseable {
    private final MongoClient client;
    private final MongoDatabase database;

    /** Connects to the named MongoDB database. */
    public MongoDocuments(ConnectionString uri, String database) {
        requireAcknowledgedWrites(uri);
        String name = databaseName(database);
        this.client = MongoClients.create(uri);
        this.database = client.getDatabase(name);
    }

    /** Loads MongoDB settings from the application environment. */
    public static MongoDocuments from(Environment environment) {
        var uri = environment.required("MONGODB_URI", value -> requireAcknowledgedWrites(new ConnectionString(value)));
        var database = environment.required("MONGODB_DATABASE", MongoDocuments::databaseName);
        return new MongoDocuments(uri, database);
    }

    /** Returns a collection repository with the supplied model mapper. */
    public <T> MongoRepository<T> repository(String collection, DocumentMapper<T> mapper) {
        return new MongoRepository<>(database.getCollection(collection), mapper);
    }

    /** Closes the MongoDB client. */
    @Override
    public void close() {
        client.close();
    }

    private static ConnectionString requireAcknowledgedWrites(ConnectionString uri) {
        var concern = Objects.requireNonNull(uri).getWriteConcern();
        if (concern != null && !concern.isAcknowledged()) {
            throw new IllegalArgumentException("MongoDB repositories require acknowledged writes");
        }
        return uri;
    }

    private static String databaseName(String name) {
        MongoNamespace.checkDatabaseNameValidity(name);
        return name;
    }
}
