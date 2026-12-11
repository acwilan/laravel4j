package io.github.acwilan.laravel4j.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Immutable metadata that can be bound around a request or carried into a job. */
public record ExecutionContext(Map<String, String> values) {
    private static final ScopedValue<ExecutionContext> CURRENT = ScopedValue.newInstance();
    private static final ExecutionContext EMPTY = new ExecutionContext(Map.of());

    /** Creates a context from the supplied values. */
    public ExecutionContext {
        values = Map.copyOf(values);
    }

    /** Returns an empty context. */
    public static ExecutionContext empty() {
        return EMPTY;
    }

    /** Returns the context bound to the current execution. */
    public static ExecutionContext current() {
        return CURRENT.orElse(EMPTY);
    }

    /** Looks up a context value by key. */
    public Optional<String> get(String key) {
        return Optional.ofNullable(values.get(Objects.requireNonNull(key, "key")));
    }

    /** Returns a context with the supplied key set to a new value. */
    public ExecutionContext with(String key, String value) {
        var copy = new HashMap<>(values);
        copy.put(key, value);
        return new ExecutionContext(copy);
    }

    /** Binds this snapshot for the operation and restores the previous binding on exit. */
    public <T, E extends Throwable> T call(ScopedValue.CallableOp<T, E> operation) throws E {
        return ScopedValue.where(CURRENT, this).call(operation);
    }

    /** Returns an executor-ready job that binds this snapshot for each invocation. */
    public Runnable wrap(Runnable job) {
        Objects.requireNonNull(job, "job");
        return () -> ScopedValue.where(CURRENT, this).run(job);
    }
}
