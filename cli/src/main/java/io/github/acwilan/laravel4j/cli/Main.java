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

/**
 * Entry point for the Laravel4j project generator.
 * Creates a starter project in a new directory under the current working directory.
 */
public final class Main {
    private static final String USAGE = "Usage: java -jar laravel4j-cli.jar new <app-name> [--starter <react|vue|server-rendered|api|ai>]";
    private static final Pattern APP_NAME = Pattern.compile("[a-z][a-z0-9]*(?:-[a-z0-9]+)*");

    private Main() {
    }

    /**
     * Prints usage or generates a new project. Invalid commands exit with status 2 and generation failures exit with status 1.
     *
     * @param args {@code --help} or {@code new <app-name> [--starter <react|vue|server-rendered|api|ai>]}. The default starter is {@code react}.
     */
    public static void main(String[] args) {
        var arguments = List.of(args);
        if (arguments.equals(List.of("--help")) || arguments.equals(List.of("-h"))
                || arguments.equals(List.of("new", "--help")) || arguments.equals(List.of("new", "-h"))) {
            System.out.println(USAGE);
            System.out.println("Create a new Laravel4j project in the current directory.");
            System.out.println("The default starter is react.");
            return;
        }
        if ((args.length != 2 && args.length != 4) || !args[0].equals("new")
                || (args.length == 4 && !args[2].equals("--starter"))) {
            System.err.println(USAGE);
            System.exit(2);
        }

        String starter = args.length == 4 ? args[3] : "react";
        if (!List.of("react", "vue", "server-rendered", "api", "ai").contains(starter)) {
            System.err.println("Unknown starter: " + starter);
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
            generate(destination, name, starter);
            System.out.println("Created " + destination);
            System.out.println("Open its README.md for build and run instructions.");
        } catch (IOException exception) {
            System.err.println("Could not create " + name + ": " + exception.getMessage());
            System.exit(1);
        }
    }

    private static void generate(Path destination, String name, String starter) throws IOException {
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
            for (String line : entries) {
                String[] fields = line.split(" ", 3);
                if (!fields[0].equals("common") && !fields[0].equals(starter)
                        && !(fields[0].equals("tasks") && List.of("react", "vue").contains(starter))
                        && !(fields[0].equals("minimal") && List.of("server-rendered", "api", "ai").contains(starter))) {
                    continue;
                }
                String entry = fields[1];
                String source = fields.length == 3 ? fields[2] : entry;
                String relative = entry.equals("gitignore") ? ".gitignore" : entry;
                Path output = destination.resolve(relative);
                createParents(output.getParent(), created);
                byte[] content = resource("/starter/" + source);
                if (entry.equals("AGENTS.md") || entry.equals("docs/ai-development.md")
                        || entry.equals("pom.xml") || entry.equals("README.md") || entry.equals("playwright.config.ts")
                        || entry.equals("src/main/java/example/tasks/WebProvider.java")) {
                    content = new String(content, StandardCharsets.UTF_8)
                            .replace("{{APP_NAME}}", name)
                            .replace("{{FRAMEWORK_VERSION}}", version)
                            .replace("{{BROWSER_ENTRY}}", starter.equals("vue") ? "frontend/main.ts" : "frontend/main.tsx")
                            .replace("{{FRONTEND}}", starter.equals("vue") ? "Vue" : "React")
                            .replace("{{FRAMEWORK_MODULE}}", starter.equals("server-rendered") ? "inertia" : "core")
                            .replace("{{AI_DEPENDENCY}}", starter.equals("ai") ? """
                                            <dependency>
                                                <groupId>io.github.acwilan.laravel4j</groupId>
                                                <artifactId>laravel4j-ai</artifactId>
                                                <version>${laravel4j.version}</version>
                                            </dependency>
                                    """ : "")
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
