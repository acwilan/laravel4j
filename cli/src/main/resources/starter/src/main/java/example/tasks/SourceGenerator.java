package example.tasks;

import javax.lang.model.SourceVersion;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

/** Scaffolds application components under the selected project root. */
final class SourceGenerator {
    private static final Set<String> RESTRICTED_TYPE_NAMES = Set.of("var", "yield", "record", "sealed", "permits");

    /** The types of application component the command can scaffold. */
    enum Kind {
        CONTROLLER("src/main/java", """
                /** Handles a request and returns a plain-text response. */
                public final class %s implements io.github.acwilan.laravel4j.core.Handler {
                    /** {@inheritDoc} */
                    @Override
                    public io.github.acwilan.laravel4j.core.Response handle(
                            io.github.acwilan.laravel4j.core.Request request) {
                        return io.github.acwilan.laravel4j.core.Response.text(200, "OK");
                    }
                }
                """),
        MIDDLEWARE("src/main/java", """
                /** Passes requests to the next handler in the middleware chain. */
                public final class %s implements io.github.acwilan.laravel4j.core.Middleware {
                    /** {@inheritDoc} */
                    @Override
                    public io.github.acwilan.laravel4j.core.Response handle(
                            io.github.acwilan.laravel4j.core.Request request,
                            io.github.acwilan.laravel4j.core.Handler next) throws Exception {
                        return next.handle(request);
                    }
                }
                """),
        PROVIDER("src/main/java", """
                /** Provides application setup and route registration hooks. */
                public final class %s implements io.github.acwilan.laravel4j.core.ServiceProvider {
                    /** Runs during service registration. */
                    @Override
                    public void register() {
                    }

                    /**
                     * Runs after providers have registered.
                     *
                     * @param router the application router
                     */
                    @Override
                    public void boot(io.github.acwilan.laravel4j.core.Router router) {
                    }
                }
                """),
        TEST("src/test/java", """
                class %s {
                    @org.junit.jupiter.api.Disabled("Implement this test")
                    @org.junit.jupiter.api.Test
                    void example() {
                        // Given

                        // When

                        // Then
                    }
                }
                """);

        private final String sourceRoot;
        private final String template;

        Kind(String sourceRoot, String template) {
            this.sourceRoot = sourceRoot;
            this.template = template;
        }
    }

    private SourceGenerator() {
    }

    static Path create(Path project, Kind kind, String name) throws IOException {
        int lastDot = name.lastIndexOf('.');
        String type = name.substring(lastDot + 1);
        if (!SourceVersion.isName(name) || name.codePoints().anyMatch(Character::isIdentifierIgnorable)
                || RESTRICTED_TYPE_NAMES.contains(type)) {
            throw new IllegalArgumentException("Expected a simple or qualified Java class name: " + name);
        }
        if (!Files.isRegularFile(project.resolve("pom.xml"), NOFOLLOW_LINKS)) {
            throw new IOException("Run make commands from the application root containing pom.xml.");
        }

        String packageName = lastDot < 0 ? "example.tasks" : name.substring(0, lastDot);
        Path directory = Path.of(kind.sourceRoot).resolve(packageName.replace('.', '/'));
        Path parent = project;
        for (Path segment : directory) {
            parent = parent.resolve(segment);
            try {
                Files.createDirectory(parent);
            } catch (FileAlreadyExistsException exception) {
                if (!Files.isDirectory(parent, NOFOLLOW_LINKS)) {
                    throw new IOException("Expected a directory at " + parent, exception);
                }
            }
        }

        Path relative = directory.resolve(type + ".java");
        String source = "package " + packageName + ";\n\n" + kind.template.formatted(type);
        try {
            Files.writeString(project.resolve(relative), source, CREATE_NEW, WRITE);
        } catch (FileAlreadyExistsException exception) {
            throw new IOException("File already exists: " + relative, exception);
        }
        return relative;
    }
}
