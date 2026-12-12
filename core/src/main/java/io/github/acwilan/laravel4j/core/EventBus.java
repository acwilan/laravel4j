package io.github.acwilan.laravel4j.core;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * An application-owned dispatcher for explicitly registered listeners.
 * The registry supports concurrent registration and dispatch. Concurrent dispatches can
 * invoke the same listener simultaneously, so listeners that share state must protect it.
 */
public final class EventBus {
    private final ConcurrentHashMap<Class<?>, List<Listener<Object>>> listeners = new ConcurrentHashMap<>();

    /**
     * Registers a listener for events with exactly this runtime class.
     *
     * @param <E> the event type
     * @param eventType the concrete runtime class to match
     * @param listener the callback to append to the registration order
     */
    public <E> void listen(Class<E> eventType, Listener<? super E> listener) {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(listener, "listener");
        listeners.computeIfAbsent(eventType, ignored -> new CopyOnWriteArrayList<>())
                .add(event -> listener.handle(eventType.cast(event)));
    }

    /**
     * Runs listeners on the calling thread in registration order under the caller's execution context.
     * A listener failure stops dispatch before subsequent listeners are invoked.
     *
     * @param event the event to deliver
     * @throws Exception if a listener throws an exception
     */
    public void dispatch(Object event) throws Exception {
        Objects.requireNonNull(event, "event");
        for (var listener : listeners.getOrDefault(event.getClass(), List.of())) {
            listener.handle(event);
        }
    }

    /**
     * Consumes events dispatched by the event bus.
     *
     * @param <E> the accepted event type
     */
    @FunctionalInterface
    public interface Listener<E> {
        /**
         * Processes the dispatched event.
         *
         * @param event the dispatched event
         * @throws Exception if processing fails
         */
        void handle(E event) throws Exception;
    }
}
