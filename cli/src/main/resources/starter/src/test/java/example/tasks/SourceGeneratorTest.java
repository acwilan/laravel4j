package example.tasks;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceGeneratorTest {
    @TempDir
    Path project;

    @BeforeEach
    void writePom() throws IOException {
        Files.createFile(project.resolve("pom.xml"));
    }

    @ParameterizedTest
    @CsvSource({
            "CONTROLLER, HomeController, src/main/java/example/tasks/HomeController.java, example.tasks, core.Handler",
            "MIDDLEWARE, example.http.Trace, src/main/java/example/http/Trace.java, example.http, core.Middleware",
            "PROVIDER, example.ext.Module, src/main/java/example/ext/Module.java, example.ext, core.ServiceProvider",
            "TEST, example.http.HomeTest, src/test/java/example/http/HomeTest.java, example.http, jupiter.api.Test"
    })
    void generatesTheRequestedSource(SourceGenerator.Kind kind, String name, String destination,
                                     String packageName, String contract) throws IOException {
        // Given
        Path target = project.resolve(destination);

        // When
        Path generated = SourceGenerator.create(project, kind, name);

        // Then
        assertThat(generated).isEqualTo(Path.of(destination));
        assertThat(Files.readString(target)).contains("package " + packageName + ";", contract);
    }

    @Test
    void repeatGenerationPreservesAnEditedFile() throws IOException {
        // Given
        Path generated = SourceGenerator.create(project, SourceGenerator.Kind.CONTROLLER, "HomeController");
        Path target = project.resolve(generated);
        Files.writeString(target, "// My edits\n");

        // When
        assertThatThrownBy(() -> SourceGenerator.create(project, SourceGenerator.Kind.CONTROLLER, "HomeController"))
                // Then
                .isInstanceOf(IOException.class)
                .hasMessageContaining("File already exists");
        assertThat(Files.readString(target)).isEqualTo("// My edits\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../Outside", "example..Invalid", "example.class", "example.record", "example.1Test"})
    void rejectsInvalidNamesBeforeWriting(String name) {
        // Given
        Path source = project.resolve("src");

        // When
        assertThatThrownBy(() -> SourceGenerator.create(project, SourceGenerator.Kind.TEST, name))
                // Then
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(source).doesNotExist();
    }
}
