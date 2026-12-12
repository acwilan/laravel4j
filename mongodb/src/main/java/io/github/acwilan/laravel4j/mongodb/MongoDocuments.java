package io.github.acwilan.laravel4j.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoNamespace;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import io.github.acwilan.laravel4j.core.Environment;

import java.util.Objects;

/**
 * Owns a MongoDB client shared by repositories for one database. Configure the
 * connection string and database name separately. Connection string options such
 * as {@code authSource} apply to the driver, while the supplied database name
 * selects the database used for collection operations.
 *
 * <p>Share one instance across repositories and {@link #close()} it at shutdown,
 * after repository operations finish. Repositories use the owned client and
 * require acknowledged writes. Driver failures propagate to callers.
 *
 * @see <a href="https://laravel.com/php/docs/13.x/mongodb">Laravel MongoDB configuration</a>
 */
public final class MongoDocuments implements AutoCloseable {
    private final MongoClient client;
    private final MongoDatabase database;

    /**
     * Creates an owned MongoDB client and selects the named database.
     *
     * @param uri the MongoDB connection string and driver options
     * @param database the database used for collection operations
     * @throws IllegalArgumentException if the write concern is unacknowledged or the database name is invalid
     */
    public MongoDocuments(ConnectionString uri, String database) {
        requireAcknowledgedWrites(uri);
        String name = databaseName(database);
        this.client = MongoClients.create(uri);
        this.database = client.getDatabase(name);
    }

    /**
     * Creates a client from the required {@code MONGODB_URI} and
     * {@code MONGODB_DATABASE} settings. The database setting is required even
     * when the URI contains a database name. Parsing failures identify the
     * offending variable without exposing its value.
     *
     * @param environment the source of the connection and database settings
     * @return an adapter to share and close at application shutdown
     * @throws IllegalArgumentException if a required setting is missing, blank, or invalid,
     * including a URI that requests unacknowledged writes
     */
    public static MongoDocuments from(Environment environment) {
        var uri = environment.required("MONGODB_URI", value -> requireAcknowledgedWrites(new ConnectionString(value)));
        var database = environment.required("MONGODB_DATABASE", MongoDocuments::databaseName);
        return new MongoDocuments(uri, database);
    }

    /**
     * Creates a collection repository that uses this adapter's client.
     *
     * @param <T> the application model type
     * @param collection the MongoDB collection name in the configured database
     * @param mapper the mapper between the model and BSON documents
     * @return the collection repository, usable while this adapter is open
     */
    public <T> MongoRepository<T> repository(String collection, DocumentMapper<T> mapper) {
        return new MongoRepository<>(database.getCollection(collection), mapper);
    }

    /** Closes the owned MongoDB client used by all repositories created by this adapter. */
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
