package io.github.acwilan.laravel4j.core;

import org.eclipse.jetty.session.DatabaseAdaptor;
import org.eclipse.jetty.session.DefaultSessionCache;
import org.eclipse.jetty.session.JDBCSessionDataStore;
import org.eclipse.jetty.session.SessionCache;
import org.eclipse.jetty.session.SessionManager;

import javax.sql.DataSource;
import java.util.Objects;

/** Selects the persistence backend for HTTP sessions. */
public final class SessionStore {
    private final DataSource dataSource;

    private SessionStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** Stores sessions in memory for the lifetime of the server. */
    public static SessionStore inMemory() {
        return new SessionStore(null);
    }

    /** Uses the application's PostgreSQL data source for Jetty session persistence. */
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
