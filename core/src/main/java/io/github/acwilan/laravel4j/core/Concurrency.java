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

/** Runs independent application tasks on virtual threads. */
public final class Concurrency {
    /**
     * Returns results in submission order within a single batch timeout.
     * A failure, timeout or caller interruption interrupts unfinished tasks.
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
