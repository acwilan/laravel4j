package io.github.acwilan.laravel4j.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Maps resource classes to policies. Register policies at startup before serving requests. */
public final class Authorization<U, A> {
    /** Decides whether a user may exercise an ability on a subject. */
    @FunctionalInterface
    public interface Policy<U, A, R> {
        /** Returns whether the user is allowed to exercise the ability. */
        boolean allows(U user, A ability, R resource);
    }

    private final Map<Class<?>, Policy<U, A, Object>> policies = new HashMap<>();

    /** Registers the policy for a subject type. */
    public <R> void register(Class<R> type, Policy<U, A, R> policy) {
        Objects.requireNonNull(type);
        Objects.requireNonNull(policy);
        if (policies.putIfAbsent(type, (user, ability, resource) ->
                policy.allows(user, ability, type.cast(resource))) != null) {
            throw new IllegalStateException("Policy already registered for " + type.getName());
        }
    }

    /** Guests and resources without an explicitly registered policy are denied. */
    public boolean allows(Optional<U> user, A ability, Object resource) {
        Objects.requireNonNull(ability);
        var policy = policies.get(resource.getClass());
        return policy != null && user.filter(actor -> policy.allows(actor, ability, resource)).isPresent();
    }
}
