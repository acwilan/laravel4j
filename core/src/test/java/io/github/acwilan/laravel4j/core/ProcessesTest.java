package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class ProcessesTest {
    @TempDir
    Path temp;

    @Test
    void preservesLiteralArgumentsAndCapturesBothStreamsAndExitStatus() throws Exception {
        // Given
        String argument = "two words & $(literal)";
        var command = command("output", argument);

        // When
        var result = Processes.run(command, Duration.ofSeconds(10));

        // Then
        assertThat(result.stdout()).isEqualTo(argument);
        assertThat(result.stderr()).isEqualTo("e".repeat(128 * 1024));
        assertThat(result.exitCode()).isEqualTo(7);
        assertThat(result.successful()).isFalse();
    }

    @Test
    void reapsChildOnTimeout() throws Exception {
        // Given
        var pidFile = temp.resolve("pid");
        var command = command("block", pidFile.toString());

        // When
        var thrown = catchThrowable(() -> Processes.run(command, Duration.ofSeconds(3)));

        // Then
        assertThat(thrown).isInstanceOf(TimeoutException.class);
        assertThat(ProcessHandle.of(Long.parseLong(Files.readString(pidFile)))
                .filter(ProcessHandle::isAlive)).isEmpty();
    }

    @Test
    void reapsChildWhenCallerIsInterrupted() throws Exception {
        // Given
        var pidFile = temp.resolve("pid");
        var command = command("block", pidFile.toString());
        var outcome = new CompletableFuture<Throwable>();
        var caller = Thread.startVirtualThread(() -> outcome.complete(
                catchThrowable(() -> Processes.run(command, Duration.ofSeconds(15)))));
        try {
            long start = System.nanoTime();
            while ((!Files.exists(pidFile) || Files.size(pidFile) == 0)
                    && System.nanoTime() - start < SECONDS.toNanos(5)) {
                Thread.sleep(10);
            }
            long pid = Long.parseLong(Files.readString(pidFile));

            // When
            caller.interrupt();

            // Then
            assertThat(outcome.get(5, SECONDS)).isInstanceOf(InterruptedException.class);
            assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive)).isEmpty();
        } finally {
            caller.interrupt();
            caller.join(Duration.ofSeconds(5));
        }
    }

    private static List<String> command(String mode, String argument) throws Exception {
        String java = ProcessHandle.current().info().command().orElseThrow();
        var classes = Path.of(ProcessProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return List.of(java, "-cp", classes.toString(), ProcessProbe.class.getName(), mode, argument);
    }
}
