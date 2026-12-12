package io.github.acwilan.laravel4j.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Maps resource classes to authorization policies. Register policies at startup before serving requests.
 * The application supplies the authenticated identity and decides how to respond to a denial.
 * @param <U> application user type
 * @param <A> application ability type
 */
public final class Authorization<U, A> {
    /**
     * Decides whether an authenticated user may exercise an ability on a resource.
     * @param <U> application user type
     * @param <A> application ability type
     * @param <R> resource type
     */
    @FunctionalInterface
    public interface Policy<U, A, R> {
        /**
         * Evaluates access to the resource.
         * @param user authenticated user
         * @param ability requested operation
         * @param resource resource to authorize
         * @return whether the user may exercise the ability
         */
        boolean allows(U user, A ability, R resource);
    }

    private final Map<Class<?>, Policy<U, A, Object>> policies = new HashMap<>();

    /**
     * Registers a policy for an exact resource class.
     * @param <R> resource type
     * @param type class handled by the policy
     * @param policy decision function for the class
     * @throws IllegalStateException if the class already has a policy
     */
    public <R> void register(Class<R> type, Policy<U, A, R> policy) {
        Objects.requireNonNull(type);
        Objects.requireNonNull(policy);
        if (policies.putIfAbsent(type, (user, ability, resource) ->
                policy.allows(user, ability, type.cast(resource))) != null) {
            throw new IllegalStateException("Policy already registered for " + type.getName());
        }
    }

    /**
     * Evaluates the policy registered for the resource's exact runtime class.
     * Guests and resources without a policy are denied.
     * @param user authenticated user, or empty for a guest
     * @param ability requested operation
     * @param resource resource to authorize
     * @return whether the registered policy grants the ability
     */
    public boolean allows(Optional<U> user, A ability, Object resource) {
        Objects.requireNonNull(ability);
        var policy = policies.get(resource.getClass());
        return policy != null && user.filter(actor -> policy.allows(actor, ability, resource)).isPresent();
    }
}
