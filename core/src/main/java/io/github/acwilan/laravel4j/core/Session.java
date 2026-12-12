package io.github.acwilan.laravel4j.core;

import jakarta.servlet.http.HttpSession;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Stores data associated with an HTTP client session. */
public final class Session {
    private final HttpSession session;

    Session(HttpSession session) {
        this.session = session;
    }

    /** Invalidates this session. */
    public void invalidate() {
        session.invalidate();
    }

    /** Returns a stored session attribute. */
    public <T> Optional<T> get(String key, Class<T> type) {
        return Optional.ofNullable(type.cast(session.getAttribute(key)));
    }

    /** Stores a session attribute. */
    public void put(String key, Object value) {
        synchronized (session) {
            session.setAttribute(key, Objects.requireNonNull(value));
        }
    }

    /** Returns an attribute, creating it if missing. */
    public <T> T getOrCreate(String key, Class<T> type, Supplier<T> factory) {
        synchronized (session) {
            return get(key, type).orElseGet(() -> {
                T value = factory.get();
                put(key, value);
                return value;
            });
        }
    }

    /** Removes and returns a session attribute. */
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
