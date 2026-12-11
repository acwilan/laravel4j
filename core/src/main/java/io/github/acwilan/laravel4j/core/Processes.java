package io.github.acwilan.laravel4j.core;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

/** Runs external programs with explicit arguments. */
public final class Processes {
    /**
     * Runs a child with closed stdin and captures its stdout and stderr as UTF-8.
     * A timeout or interruption terminates and reaps the direct child.
     */
    public static Result run(List<String> command, Duration timeout)
            throws IOException, InterruptedException, TimeoutException {
        var arguments = List.copyOf(command);
        if (arguments.isEmpty() || arguments.getFirst().isBlank()) {
            throw new IllegalArgumentException("command must name an executable");
        }
        long timeoutNanos = timeout.toNanos();
        if (timeoutNanos <= 0) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }

        // Redirect both streams so a full pipe cannot block the child.
        var directory = Files.createTempDirectory("laravel4j-process-");
        var stdout = directory.resolve("stdout");
        var stderr = directory.resolve("stderr");
        try {
            var child = new ProcessBuilder(arguments)
                    .redirectOutput(stdout.toFile())
                    .redirectError(stderr.toFile())
                    .start();
            try {
                child.getOutputStream().close();
                if (!child.waitFor(timeoutNanos, NANOSECONDS)) {
                    throw new TimeoutException("Child process timed out");
                }
                return new Result(child.exitValue(), Files.readString(stdout), Files.readString(stderr));
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly().onExit().join();
                }
            }
        } finally {
            try {
                Files.deleteIfExists(stdout);
            } finally {
                try {
                    Files.deleteIfExists(stderr);
                } finally {
                    Files.delete(directory);
                }
            }
        }
    }

    /** The exit status and captured output of a process. */
    public record Result(int exitCode, String stdout, String stderr) {
        /** Reports whether the process exited with code zero. */
        public boolean successful() {
            return exitCode == 0;
        }
    }

    private Processes() {
    }
}
