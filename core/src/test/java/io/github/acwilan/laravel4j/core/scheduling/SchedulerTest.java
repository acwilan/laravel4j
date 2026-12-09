package io.github.acwilan.laravel4j.core.scheduling;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchedulerTest {
    @ParameterizedTest
    @CsvSource({
            "'0 0 1 * *', UTC, 2026-12-31T23:59:59Z, false",
            "'0 0 1 * *', UTC, 2027-01-01T00:00:59Z, true",
            "'0 0 1 * *', UTC, 2027-01-01T00:01:00Z, false",
            "'*/15 9-17 * * MON-FRI', UTC, 2026-12-07T09:15:00Z, true",
            "'*/15 9-17 * * MON-FRI', UTC, 2026-12-06T09:15:00Z, false",
            "'0 0 1 * MON', UTC, 2026-12-07T00:00:00Z, true",
            "'0 0 1 * MON', UTC, 2026-12-01T00:00:00Z, true",
            "'0 0 1 * *', America/Guatemala, 2027-01-01T00:00:00Z, false",
            "'0 0 1 * *', America/Guatemala, 2027-01-01T06:00:00Z, true",
            "'30 1 * * *', America/New_York, 2026-11-01T05:30:00Z, true",
            "'30 1 * * *', America/New_York, 2026-11-01T06:30:00Z, true",
            "'30 2 * * *', America/New_York, 2026-03-08T07:30:00Z, false"
    })
    void runsOnlyInMatchingCivilMinutes(String expression, String zone, Instant instant, boolean due)
            throws InterruptedException {
        // Given
        var runs = new ArrayList<String>();
        var scheduler = new Scheduler(Clock.fixed(instant, ZoneOffset.UTC));
        scheduler.cron("task", expression, ZoneId.of(zone), () -> runs.add("task"));

        // When
        var failures = scheduler.runDue(null);

        // Then
        assertThat(failures).isEmpty();
        assertThat(runs).hasSize(due ? 1 : 0);
    }

    @Test
    void rejectsInvalidCronAtRegistration() {
        // Given
        var scheduler = new Scheduler(Clock.systemUTC());

        // When / Then
        assertThatThrownBy(() -> scheduler.cron("task", "60 * * * *", ZoneOffset.UTC, () -> {}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportsFailureAndContinuesRunningDueActions() throws InterruptedException {
        // Given
        var runs = new ArrayList<String>();
        var scheduler = new Scheduler(Clock.systemUTC());
        var failure = new IllegalStateException("Failed");
        scheduler.cron("first", "* * * * *", ZoneOffset.UTC, () -> { throw failure; });
        scheduler.cron("second", "* * * * *", ZoneOffset.UTC, () -> runs.add("second"));

        // When
        var failures = scheduler.runDue(null);

        // Then
        assertThat(failures).containsExactly(new Scheduler.Failure("first", failure));
        assertThat(runs).containsExactly("second");
    }
}
