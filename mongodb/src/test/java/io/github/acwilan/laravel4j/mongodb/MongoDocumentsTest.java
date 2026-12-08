package io.github.acwilan.laravel4j.mongodb;

import io.github.acwilan.laravel4j.core.Environment;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.GenericContainer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MongoDocumentsTest {
    @Test
    void requiresAnIndependentDatabaseName() {
        // Given
        var environment = new Environment(Map.of(
                "MONGODB_URI", "mongodb://localhost/from-uri",
                "DB_URL", "jdbc:postgresql://localhost/sql"));

        // When / Then
        assertThatThrownBy(() -> MongoDocuments.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing environment variable MONGODB_DATABASE");
    }

    @Test
    void rejectsUnacknowledgedWritesBeforeConnecting() {
        // Given
        var environment = new Environment(Map.of(
                "MONGODB_URI", "mongodb://localhost/?w=0",
                "MONGODB_DATABASE", "test_documents"));

        // When / Then
        assertThatThrownBy(() -> MongoDocuments.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid environment variable MONGODB_URI");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
    void persistsAndMapsDocumentCrud() {
        // Given
        try (var mongo = new GenericContainer<>("mongo:8.0").withExposedPorts(27017)) {
            mongo.start();
            String uri = "mongodb://" + mongo.getHost() + ":" + mongo.getMappedPort(27017)
                    + "/?serverSelectionTimeoutMS=10000";
            var environment = new Environment(Map.of("MONGODB_URI", uri, "MONGODB_DATABASE", "test_documents"));
            try (var documents = MongoDocuments.from(environment)) {
                var notes = documents.repository("notes", new NoteMapper());

                // When
                ObjectId id = notes.insert(new Note(null, "Draft", List.of("inbox")));
                var inserted = notes.find(id);
                var updated = new Note(id, "Published", List.of("archive", "public"));
                boolean replaced = notes.replace(id, updated);
                var readBack = notes.find(id);
                boolean deleted = notes.delete(id);

                // Then
                assertThat(inserted).contains(new Note(id, "Draft", List.of("inbox")));
                assertThat(replaced).isTrue();
                assertThat(readBack).contains(updated);
                assertThat(deleted).isTrue();
                assertThat(notes.find(id)).isEmpty();
                assertThat(notes.replace(id, updated)).isFalse();
                assertThat(notes.delete(id)).isFalse();
            }
        }
    }

    private record Note(ObjectId id, String title, List<String> tags) {}

    private static final class NoteMapper implements DocumentMapper<Note> {
        @Override
        public Document write(Note note) {
            return new Document("title", note.title()).append("tags", note.tags());
        }

        @Override
        public Note read(Document document) {
            return new Note(document.getObjectId("_id"), document.getString("title"),
                    document.getList("tags", String.class));
        }
    }
}
