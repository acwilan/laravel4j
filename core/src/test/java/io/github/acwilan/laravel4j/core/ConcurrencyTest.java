package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class ConcurrencyTest {
    @Test
    void returnsResultsInInputOrderAndLimitsActiveTasks() throws Exception {
        // Given
        var releaseFirst = new CountDownLatch(1);
        var context = ExecutionContext.empty().with("trace", "batch");
        List<Callable<String>> tasks = List.of(
                () -> {
                    assertThat(Thread.currentThread().isVirtual()).isTrue();
                    assertThat(releaseFirst.await(5, SECONDS)).isTrue();
                    return ExecutionContext.current().get("trace").orElseThrow();
                },
                () -> "second",
                () -> {
                    releaseFirst.countDown();
                    return null;
                });

        // When
        var results = context.call(() -> Concurrency.run(tasks, 2, Duration.ofSeconds(10)));

        // Then
        assertThat(results).containsExactly("batch", "second", null);
    }

    @Test
    void cancelsActiveTaskAndLeavesPendingTaskUnstartedOnFailure() throws Exception {
        // Given
        var started = new CountDownLatch(1);
        var cleanedUp = new CountDownLatch(1);
        var pendingStarted = new AtomicBoolean();
        var failure = new IllegalStateException("failed");
        List<Callable<Void>> tasks = List.of(
                () -> blockUntilInterrupted(started, cleanedUp),
                () -> {
                    assertThat(started.await(5, SECONDS)).isTrue();
                    throw failure;
                },
                () -> {
                    pendingStarted.set(true);
                    return null;
                });

        // When
        var thrown = catchThrowable(() -> Concurrency.run(tasks, 2, Duration.ofSeconds(10)));

        // Then
        assertThat(thrown).isInstanceOf(ExecutionException.class).hasCause(failure);
        assertThat(cleanedUp.await(5, SECONDS)).isTrue();
        assertThat(pendingStarted).isFalse();
    }

    @Test
    void cancelsActiveTaskWhenBatchTimesOut() throws Exception {
        // Given
        var started = new CountDownLatch(1);
        var cleanedUp = new CountDownLatch(1);
        List<Callable<Void>> tasks = List.of(() -> blockUntilInterrupted(started, cleanedUp));

        // When
        var thrown = catchThrowable(() -> Concurrency.run(tasks, 1, Duration.ofSeconds(1)));

        // Then
        assertThat(thrown).isInstanceOf(TimeoutException.class);
        assertThat(cleanedUp.await(5, SECONDS)).isTrue();
    }

    private static Void blockUntilInterrupted(CountDownLatch started, CountDownLatch cleanedUp)
            throws InterruptedException {
        try {
            started.countDown();
            new CountDownLatch(1).await();
            return null;
        } finally {
            cleanedUp.countDown();
        }
    }
}
