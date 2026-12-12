package io.github.acwilan.laravel4j.core;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

/** Runs external programs with explicit arguments passed directly to {@link ProcessBuilder}. */
public final class Processes {
    /**
     * Runs a child with closed stdin and captures its stdout and stderr as UTF-8.
     * The runner owns the temporary capture files and deletes them before returning.
     * A timeout or interruption terminates and reaps the direct child. Descendant
     * processes can outlive it.
     *
     * @param command the executable followed by its literal arguments
     * @param timeout how long to wait for the child after starting it and closing stdin
     * @return the exit code and captured output, including for a nonzero exit
     * @throws IllegalArgumentException if the executable is missing or blank, or the timeout is nonpositive
     * @throws ArithmeticException if the timeout overflows nanoseconds
     * @throws IOException if process startup, stream setup, or capture file operations fail
     * @throws InterruptedException if the caller is interrupted before starting or while waiting for the child
     * @throws TimeoutException if the child does not exit within the allotted time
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

    /**
     * The exit status and captured output of a process.
     *
     * @param exitCode the child process exit code
     * @param stdout the captured standard output decoded as UTF-8
     * @param stderr the captured standard error decoded as UTF-8
     */
    public record Result(int exitCode, String stdout, String stderr) {
        /**
         * Reports whether the process exited with code zero.
         *
         * @return whether the exit code is zero
         */
        public boolean successful() {
            return exitCode == 0;
        }
    }

    private Processes() {
    }
}
