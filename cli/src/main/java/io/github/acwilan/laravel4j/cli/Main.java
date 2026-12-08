package io.github.acwilan.laravel4j.cli;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class Main {
    private static final String USAGE = "Usage: java -jar laravel4j-cli.jar new <app-name>";
    private static final Pattern APP_NAME = Pattern.compile("[a-z][a-z0-9]*(?:-[a-z0-9]+)*");

    private Main() {
    }

    public static void main(String[] args) {
        var arguments = List.of(args);
        if (arguments.equals(List.of("--help")) || arguments.equals(List.of("-h"))
                || arguments.equals(List.of("new", "--help")) || arguments.equals(List.of("new", "-h"))) {
            System.out.println(USAGE);
            System.out.println("Create a new Laravel4j project in the current directory.");
            return;
        }
        if (args.length != 2 || !args[0].equals("new")) {
            System.err.println(USAGE);
            System.exit(2);
        }

        String name = args[1];
        if (name.length() > 64 || !APP_NAME.matcher(name).matches()) {
            System.err.println("Use a lowercase app name starting with a letter, with optional digits and hyphens.");
            System.exit(2);
        }

        try {
            Path destination = Path.of(name).toAbsolutePath();
            generate(destination, name);
            System.out.println("Created " + destination);
            System.out.println("Open its README.md to start PostgreSQL, build, migrate, and run the app.");
        } catch (IOException exception) {
            System.err.println("Could not create " + name + ": " + exception.getMessage());
            System.exit(1);
        }
    }

    private static void generate(Path destination, String name) throws IOException {
        String version = Main.class.getPackage().getImplementationVersion();
        if (version == null) {
            throw new IOException("Run the packaged Laravel4j CLI JAR");
        }
        List<String> entries = new String(resource("/starter.files"), StandardCharsets.UTF_8).lines().toList();
        try {
            Files.createDirectory(destination);
        } catch (FileAlreadyExistsException exception) {
            throw new IOException("The destination already exists: " + destination, exception);
        }
        List<Path> created = new ArrayList<>(List.of(destination));
        try {
            for (String entry : entries) {
                String relative = entry.equals("gitignore") ? ".gitignore" : entry;
                Path output = destination.resolve(relative);
                createParents(output.getParent(), created);
                byte[] content = resource("/starter/" + entry);
                if (entry.equals("pom.xml") || entry.equals("README.md") || entry.equals("playwright.config.ts")) {
                    content = new String(content, StandardCharsets.UTF_8)
                            .replace("{{APP_NAME}}", name)
                            .replace("{{FRAMEWORK_VERSION}}", version)
                            .getBytes(StandardCharsets.UTF_8);
                }
                Files.createFile(output);
                created.add(output);
                Files.write(output, content);
            }
            Path wrapper = destination.resolve("mvnw");
            if (Files.getFileAttributeView(wrapper, PosixFileAttributeView.class) != null) {
                var permissions = Files.getPosixFilePermissions(wrapper);
                permissions.add(PosixFilePermission.OWNER_EXECUTE);
                permissions.add(PosixFilePermission.GROUP_EXECUTE);
                permissions.add(PosixFilePermission.OTHERS_EXECUTE);
                Files.setPosixFilePermissions(wrapper, permissions);
            }
        } catch (IOException exception) {
            for (Path output : created.reversed()) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException cleanupFailure) {
                    exception.addSuppressed(cleanupFailure);
                }
            }
            throw exception;
        }
    }

    private static void createParents(Path directory, List<Path> created) throws IOException {
        if (!created.contains(directory)) {
            createParents(directory.getParent(), created);
            Files.createDirectory(directory);
            created.add(directory);
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream stream = Main.class.getResourceAsStream(name)) {
            if (stream == null) {
                throw new FileNotFoundException("Missing generator resource " + name);
            }
            return stream.readAllBytes();
        }
    }
}
