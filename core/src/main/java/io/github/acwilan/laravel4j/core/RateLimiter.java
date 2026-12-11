package io.github.acwilan.laravel4j.core;

import io.github.acwilan.laravel4j.core.cache.CacheStore;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Function;

/** Builds fixed-window middleware backed by a shared or local cache. */
public final class RateLimiter {
    private final CacheStore store;
    private final Clock clock;

    /** Creates a rate limiter with the given request limit and time window. */
    public RateLimiter(CacheStore store) {
        this(store, Clock.systemUTC());
    }

    /** Creates a rate limiter with a caller-supplied clock. */
    public RateLimiter(CacheStore store, Clock clock) {
        this.store = Objects.requireNonNull(store);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Shares one quota across all requests using this policy name. */
    public Middleware route(String policy, int maxRequests, Duration window) {
        return policy("route", policy, maxRequests, window, request -> "");
    }

    /** Gives each application-provided account key its own quota within this policy. */
    public Middleware account(String policy, int maxRequests, Duration window,
                              Function<Request, String> accountKey) {
        return policy("account", policy, maxRequests, window, Objects.requireNonNull(accountKey));
    }

    private Middleware policy(String scope, String policy, int maxRequests, Duration window,
                              Function<Request, String> keyResolver) {
        if (policy.isBlank() || maxRequests < 1 || maxRequests == Integer.MAX_VALUE
                || window.isZero() || window.isNegative() || window.getNano() != 0) {
            throw new IllegalArgumentException("Rate limits require a policy name, a positive quota below Integer.MAX_VALUE, "
                    + "and a positive whole-second window.");
        }
        long seconds = window.toSeconds();
        String prefix = "rate-limit:" + scope + ":" + hash(policy) + ":" + maxRequests + ":" + seconds + ":";
        return (request, next) -> {
            String identity = keyResolver.apply(request);
            if (identity == null || (scope.equals("account") && identity.isBlank())) {
                throw new IllegalStateException("Rate limit policy requires an account key.");
            }

            long now = clock.instant().getEpochSecond();
            long bucket = Math.floorDiv(now, seconds);
            long retryAfter = seconds - Math.floorMod(now, seconds);
            long hits = store.increment(prefix + bucket + ":" + hash(identity), window, maxRequests + 1);
            Response response = hits > maxRequests
                    ? Response.text(429, "Too Many Requests")
                            .withHeader("Retry-After", Long.toString(retryAfter))
                            .withHeader("X-RateLimit-Reset", Long.toString(now + retryAfter))
                            .withHeader("Cache-Control", "no-store")
                    : next.handle(request);
            return withQuotaHeaders(response, maxRequests, Math.max(0, maxRequests - hits));
        };
    }

    private static Response withQuotaHeaders(Response response, int limit, long remaining) {
        // A downstream limiter may already have supplied the headers for its policy.
        if (response.headers().containsKey("X-RateLimit-Limit")) {
            return response;
        }
        return response.withHeader("X-RateLimit-Limit", Integer.toString(limit))
                .withHeader("X-RateLimit-Remaining", Long.toString(remaining));
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }
}
