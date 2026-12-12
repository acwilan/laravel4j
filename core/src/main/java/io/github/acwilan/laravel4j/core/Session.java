package io.github.acwilan.laravel4j.core;

import jakarta.servlet.http.HttpSession;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Provides access to server-side attributes associated with an HTTP session.
 * Obtain an instance through {@link Request#session()} or {@link Request#existingSession()}.
 * Jetty expires application sessions after 30 minutes of inactivity. A session handle
 * becomes unusable after expiry or invalidation.
 */
public final class Session {
    private final HttpSession session;

    Session(HttpSession session) {
        this.session = session;
    }

    /**
     * Discards all attributes and invalidates this session.
     * @throws IllegalStateException if the session has already been invalidated
     */
    public void invalidate() {
        session.invalidate();
    }

    /**
     * Reads the named attribute.
     * @param <T> expected attribute type
     * @param key attribute name
     * @param type class used to cast the stored value
     * @return the stored value, or empty if absent
     * @throws ClassCastException if the value has the wrong type
     * @throws IllegalStateException if the session has been invalidated
     */
    public <T> Optional<T> get(String key, Class<T> type) {
        return Optional.ofNullable(type.cast(session.getAttribute(key)));
    }

    /**
     * Sets or replaces an attribute. Use serializable values with {@link SessionStore#postgres(javax.sql.DataSource)}.
     * @param key attribute name
     * @param value non-null attribute value
     * @throws IllegalStateException if the session has been invalidated
     */
    public void put(String key, Object value) {
        synchronized (session) {
            session.setAttribute(key, Objects.requireNonNull(value));
        }
    }

    /**
     * Returns the existing attribute or stores the factory result while holding the local session lock.
     * @param <T> attribute type
     * @param key attribute name
     * @param type class used to cast an existing value
     * @param factory supplier of a non-null value, invoked only if the attribute is absent
     * @return the existing or newly stored value
     * @throws ClassCastException if an existing value has the wrong type
     * @throws IllegalStateException if the session has been invalidated
     */
    public <T> T getOrCreate(String key, Class<T> type, Supplier<T> factory) {
        synchronized (session) {
            return get(key, type).orElseGet(() -> {
                T value = factory.get();
                put(key, value);
                return value;
            });
        }
    }

    /**
     * Tests and removes a matching attribute while holding the local session lock.
     * @param <T> attribute type
     * @param key attribute name
     * @param type class used to cast the stored value
     * @param condition predicate that must accept the value before it is removed
     * @return the removed value, or empty if absent or rejected by the predicate
     * @throws ClassCastException if the value has the wrong type
     * @throws IllegalStateException if the session has been invalidated
     */
    public <T> Optional<T> take(String key, Class<T> type, Predicate<T> condition) {
        synchronized (session) {
            Optional<T> value = get(key, type).filter(condition);
            if (value.isPresent()) {
                session.removeAttribute(key);
            }
            return value;
        }
    }

    String id() {
        return session.getId();
    }
}
