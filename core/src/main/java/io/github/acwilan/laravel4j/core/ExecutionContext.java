package io.github.acwilan.laravel4j.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable metadata that can be bound around a request or carried into a job.
 * A snapshot may be shared between threads. Use {@link #wrap(Runnable)} to bind it
 * when executing work on another thread.
 *
 * @param values the immutable map of metadata
 */
public record ExecutionContext(Map<String, String> values) {
    private static final ScopedValue<ExecutionContext> CURRENT = ScopedValue.newInstance();
    private static final ExecutionContext EMPTY = new ExecutionContext(Map.of());

    /**
     * Creates a context by taking an immutable copy of the supplied map.
     *
     * @param values the metadata to copy
     * @throws NullPointerException if the map, a key, or a value is null
     */
    public ExecutionContext {
        values = Map.copyOf(values);
    }

    /**
     * Returns the shared empty context.
     *
     * @return the empty context
     */
    public static ExecutionContext empty() {
        return EMPTY;
    }

    /**
     * Finds the innermost context bound to the current execution.
     *
     * @return the bound context, or the empty context when unbound
     */
    public static ExecutionContext current() {
        return CURRENT.orElse(EMPTY);
    }

    /**
     * Looks up a context value by key.
     *
     * @param key the metadata key
     * @return the associated value, or empty if absent
     */
    public Optional<String> get(String key) {
        return Optional.ofNullable(values.get(Objects.requireNonNull(key, "key")));
    }

    /**
     * Creates a derived snapshot with a value added or replaced.
     *
     * @param key the metadata key
     * @param value the new value
     * @return the derived context
     */
    public ExecutionContext with(String key, String value) {
        var copy = new HashMap<>(values);
        copy.put(key, value);
        return new ExecutionContext(copy);
    }

    /**
     * Binds this snapshot for the operation and restores the previous binding on exit.
     *
     * @param <T> the result type
     * @param <E> the failure type
     * @param operation the operation to invoke under this binding
     * @return the operation's result
     * @throws E if the operation fails
     */
    public <T, E extends Throwable> T call(ScopedValue.CallableOp<T, E> operation) throws E {
        return ScopedValue.where(CURRENT, this).call(operation);
    }

    /**
     * Wraps a job so each invocation binds this snapshot and restores the previous binding
     * on exit, including when the job throws.
     *
     * @param job the work to perform
     * @return a runnable that executes the job under this binding
     */
    public Runnable wrap(Runnable job) {
        Objects.requireNonNull(job, "job");
        return () -> ScopedValue.where(CURRENT, this).run(job);
    }
}
