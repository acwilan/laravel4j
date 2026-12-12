package io.github.acwilan.laravel4j.core.scheduling;

import com.cronutils.model.CronType;
import com.cronutils.model.definition.CronDefinitionBuilder;
import com.cronutils.model.time.ExecutionTime;
import com.cronutils.parser.CronParser;
import io.github.acwilan.laravel4j.core.cache.CacheStore;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Registers named actions evaluated against the current minute in each action's time zone.
 * Complete registration before starting execution. Use
 * {@link io.github.acwilan.laravel4j.core.Application Application} to manage a recurring
 * worker or invoke {@link #runDue(CacheStore)} directly.
 */
public final class Scheduler {
    private static final Duration CLAIM_WINDOW = Duration.ofMinutes(5);

    private final Clock clock;
    private final CronParser parser = new CronParser(CronDefinitionBuilder.instanceDefinitionFor(CronType.UNIX));
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    /**
     * Creates an empty scheduler.
     *
     * @param clock the clock used to determine the current minute
     */
    public Scheduler(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Registers an action that is eligible on every evaluation of a matching minute.
     *
     * @param name the unique, nonblank schedule name
     * @param expression the five-field Unix cron expression
     * @param zone the time zone in which to match the expression
     * @param action the work to run
     * @throws IllegalArgumentException if the name or expression is invalid, or the name is already registered
     */
    public void cron(String name, String expression, ZoneId zone, Action action) {
        register(name, expression, zone, null, action);
    }

    /**
     * Registers an action whose due minute is claimed through a cache before attempting
     * to acquire a named lease. A busy lease skips the claimed occurrence. Use the same
     * cache namespace and schedule name across workers. When the lease expires, a later
     * occurrence may run while the earlier action is still active.
     *
     * @param name the unique, nonblank schedule name
     * @param expression the five-field Unix cron expression
     * @param zone the time zone in which to match the expression
     * @param lease the maximum lease lifetime before another worker may acquire it
     * @param action the work to run
     * @throws IllegalArgumentException if the name, expression, or lease is invalid, or the name is already registered
     */
    public void withoutOverlapping(String name, String expression, ZoneId zone, Duration lease, Action action) {
        CacheStore.ttlMillis(lease);
        register(name, expression, zone, lease, action);
    }

    /**
     * Reports whether any registered action needs a cache for claims and leases.
     *
     * @return whether a non-overlapping schedule is registered
     */
    public boolean requiresSharedCache() {
        return entries.values().stream().anyMatch(entry -> entry.lease() != null);
    }

    /**
     * Evaluates the current minute and runs due actions synchronously in registration order.
     * A civil minute repeated when clocks move backward can match at both instants.
     * Failures are collected and evaluation continues unless interrupted.
     *
     * @param cache the claim and lease store, which may be null when no protected schedules are registered
     * @return an immutable list of failures in evaluation order
     * @throws InterruptedException if a scheduled action throws an interruption
     * @throws NullPointerException if a protected schedule is registered and the cache is null
     */
    public List<Failure> runDue(CacheStore cache) throws InterruptedException {
        if (requiresSharedCache()) {
            Objects.requireNonNull(cache, "Protected schedules require a cache store.");
        }
        Instant minute = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        var failures = new ArrayList<Failure>();
        for (var entry : entries.values()) {
            try {
                // Match civil time, including both instants of a repeated DST minute.
                var local = minute.atZone(entry.zone()).toLocalDateTime().atZone(ZoneOffset.UTC);
                if (entry.cron().isMatch(local)) {
                    run(entry, minute, cache);
                }
            } catch (InterruptedException interrupted) {
                throw interrupted;
            } catch (Exception failure) {
                failures.add(new Failure(entry.name(), failure));
            }
        }
        return List.copyOf(failures);
    }

    /** An action invoked when a schedule is due. */
    @FunctionalInterface
    public interface Action {
        /**
         * Executes the scheduled work.
         *
         * @throws Exception if execution fails
         */
        void run() throws Exception;
    }

    /**
     * A failure encountered while evaluating or running a schedule.
     *
     * @param name the registered schedule name
     * @param cause the exception that was reported
     */
    public record Failure(String name, Exception cause) {}

    private void register(String name, String expression, ZoneId zone, Duration lease, Action action) {
        if (name.isBlank() || name.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Schedule name must be nonblank and contain no NUL characters.");
        }
        var cron = parser.parse(expression).validate();
        var entry = new Entry(name, ExecutionTime.forCron(cron), Objects.requireNonNull(zone), lease,
                Objects.requireNonNull(action));
        if (entries.putIfAbsent(name, entry) != null) {
            throw new IllegalArgumentException("Duplicate schedule name: " + name);
        }
    }

    private void run(Entry entry, Instant minute, CacheStore cache) throws Exception {
        if (entry.lease() == null) {
            entry.action().run();
            return;
        }
        String key = "schedule:" + entry.name();
        // Rotate claim keys hourly so PostgreSQL doesn't accumulate a row per run.
        long slot = Math.floorMod(Math.floorDiv(minute.getEpochSecond(), 60), 60);
        Instant deadline = minute.plus(CLAIM_WINDOW);
        if (!clock.instant().isBefore(deadline)
                || !cache.add(key + ":" + slot, minute.toString(), CLAIM_WINDOW)
                || !clock.instant().isBefore(deadline)) {
            return;
        }
        var owner = cache.tryLock(key, entry.lease());
        if (owner.isEmpty()) {
            return;
        }
        try {
            entry.action().run();
        } finally {
            cache.releaseLock(key, owner.orElseThrow());
        }
    }

    /** A registered schedule and its action. */
    private record Entry(String name, ExecutionTime cron, ZoneId zone, Duration lease, Action action) {}
}
