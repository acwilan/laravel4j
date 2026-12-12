package io.github.acwilan.laravel4j.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

/** Runs independent application tasks on virtual threads using a separate executor for each batch. */
public final class Concurrency {
    /**
     * Runs tasks with the calling thread's {@linkplain ExecutionContext#current() execution context}.
     * A failure, timeout or caller interruption requests interruption of unfinished tasks.
     * This method may return before tasks that ignore interruption have stopped.
     *
     * @param <T> the task result type
     * @param tasks the tasks to execute
     * @param parallelism the maximum number of tasks in flight
     * @param timeout the time budget for the entire batch
     * @return an unmodifiable list of results in input order, including any null results
     * @throws IllegalArgumentException if parallelism or timeout is nonpositive
     * @throws ArithmeticException if the timeout overflows nanoseconds
     * @throws ExecutionException if a task fails
     * @throws InterruptedException if the caller is interrupted while running the batch
     * @throws TimeoutException if the batch exceeds its time budget
     */
    public static <T> List<T> run(List<? extends Callable<? extends T>> tasks, int parallelism, Duration timeout)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (parallelism < 1) {
            throw new IllegalArgumentException("parallelism must be positive");
        }
        long timeoutNanos = timeout.toNanos();
        if (timeoutNanos <= 0) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        var batch = List.copyOf(tasks);
        if (batch.isEmpty()) {
            return List.of();
        }

        long start = System.nanoTime();
        var context = ExecutionContext.current();
        var results = new ArrayList<T>(Collections.nCopies(batch.size(), null));
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        var completion = new ExecutorCompletionService<IndexedResult<T>>(executor);
        var pending = new HashSet<Future<IndexedResult<T>>>();
        int next = 0;
        try {
            while (next < batch.size() || !pending.isEmpty()) {
                while (next < batch.size() && pending.size() < parallelism) {
                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }
                    if (System.nanoTime() - start >= timeoutNanos) {
                        throw new TimeoutException("Concurrent batch timed out");
                    }
                    int index = next++;
                    pending.add(completion.submit(() ->
                            new IndexedResult<>(index, context.call(batch.get(index)::call))));
                }

                long remaining = timeoutNanos - (System.nanoTime() - start);
                var finished = completion.poll(remaining, NANOSECONDS);
                if (finished == null) {
                    throw new TimeoutException("Concurrent batch timed out");
                }
                pending.remove(finished);
                var result = finished.get();
                results.set(result.index(), result.value());
            }
            return Collections.unmodifiableList(results);
        } finally {
            pending.forEach(task -> task.cancel(true));
            executor.shutdown();
        }
    }

    private Concurrency() {
    }

    /** A task result paired with its position in the submitted batch. */
    private record IndexedResult<T>(int index, T value) {
    }
}
