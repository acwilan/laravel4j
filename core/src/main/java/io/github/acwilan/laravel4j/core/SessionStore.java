package io.github.acwilan.laravel4j.core;

import org.eclipse.jetty.session.DatabaseAdaptor;
import org.eclipse.jetty.session.DefaultSessionCache;
import org.eclipse.jetty.session.JDBCSessionDataStore;
import org.eclipse.jetty.session.SessionCache;
import org.eclipse.jetty.session.SessionManager;

import javax.sql.DataSource;
import java.util.Objects;

/**
 * Selects the persistence backend for HTTP sessions at application startup.
 * Jetty manages session IDs, attributes, and expiration using the selected backend.
 */
public final class SessionStore {
    private final DataSource dataSource;

    private SessionStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * Selects server-local, in-memory sessions.
     * @return a store whose sessions are lost when the server stops
     */
    public static SessionStore inMemory() {
        return new SessionStore(null);
    }

    /**
     * Selects Jetty's JDBC session persistence so server instances can share session data.
     * @param dataSource application-managed PostgreSQL data source
     * @return a store that persists serializable session attributes
     */
    public static SessionStore postgres(DataSource dataSource) {
        return new SessionStore(Objects.requireNonNull(dataSource));
    }

    void configure(SessionManager sessions) {
        if (dataSource == null) {
            return;
        }
        var adaptor = new DatabaseAdaptor();
        adaptor.setDatasource(dataSource);
        var store = new JDBCSessionDataStore();
        store.setDatabaseAdaptor(adaptor);
        var cache = new DefaultSessionCache(sessions);
        cache.setSessionDataStore(store);
        cache.setEvictionPolicy(SessionCache.EVICT_ON_SESSION_EXIT);
        cache.setFlushOnResponseCommit(true);
        sessions.setSessionCache(cache);
    }
}
