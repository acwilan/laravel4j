package io.github.acwilan.laravel4j.core;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** An application-owned dispatcher for explicitly registered listeners. */
public final class EventBus {
    private final ConcurrentHashMap<Class<?>, List<Listener<Object>>> listeners = new ConcurrentHashMap<>();

    /** Registers a listener for events with exactly this runtime class. */
    public <E> void listen(Class<E> eventType, Listener<? super E> listener) {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(listener, "listener");
        listeners.computeIfAbsent(eventType, ignored -> new CopyOnWriteArrayList<>())
                .add(event -> listener.handle(eventType.cast(event)));
    }

    /** Runs listeners on the calling thread in registration order and propagates the first failure. */
    public void dispatch(Object event) throws Exception {
        Objects.requireNonNull(event, "event");
        for (var listener : listeners.getOrDefault(event.getClass(), List.of())) {
            listener.handle(event);
        }
    }

    /** Consumes events dispatched by the event bus. */
    @FunctionalInterface
    public interface Listener<E> {
        /** Processes the dispatched event. */
        void handle(E event) throws Exception;
    }
}
