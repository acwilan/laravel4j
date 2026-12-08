package io.github.acwilan.laravel4j.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

public final class ProcessProbe {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("block")) {
            Files.writeString(Path.of(args[1]), Long.toString(ProcessHandle.current().pid()));
            new CountDownLatch(1).await();
        }
        System.out.print(args[1]);
        System.err.print("e".repeat(128 * 1024));
        System.exit(7);
    }
}
