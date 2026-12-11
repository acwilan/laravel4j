package io.github.acwilan.laravel4j.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.acwilan.laravel4j.ai.ModelProvider.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeModelProviderTest {
    @Test
    void scriptsGenerationsInOrderAndRecordsRequests() throws Exception {
        // Given
        var fake = new FakeModelProvider();
        ModelProvider provider = fake;
        var request = new GenerationRequest("test", "Weather?");
        var call = new Generation("", List.of(new ToolCall("call_1", "weather", "{}")));
        var answer = new Generation("{\"weather\":\"sunny\"}", List.of());
        fake.enqueueGeneration(call);
        fake.enqueueGeneration(answer);

        // When
        var first = provider.generate(request);
        var second = provider.generate(request);

        // Then
        assertThat(List.of(first, second)).containsExactly(call, answer);
        assertThat(fake.generationRequests()).containsExactly(request, request);
        assertThatThrownBy(() -> provider.generate(request)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closesAStreamWithoutConsumingRemainingChunks() throws Exception {
        // Given
        var fake = new FakeModelProvider();
        var request = new GenerationRequest("test", "Hello");
        fake.enqueueStream(List.of("one", "two"));

        // When
        var stream = fake.stream(request);
        var first = stream.next();
        stream.close();

        // Then
        assertThat(first).contains("one");
        assertThat(stream.next()).isEmpty();
        assertThat(fake.streamRequests()).containsExactly(request);
    }

    @Test
    void returnsScriptedEmbeddings() {
        // Given
        var fake = new FakeModelProvider();
        fake.enqueueEmbeddings(List.of(List.of(0.25, 0.75)));

        // When
        var vectors = fake.embed("embedding-test", List.of("sample"));

        // Then
        assertThat(vectors).containsExactly(List.of(0.25, 0.75));
        assertThat(fake.embeddingRequests())
                .containsExactly(new FakeModelProvider.EmbeddingRequest("embedding-test", List.of("sample")));
    }

    @Test
    void returnsAScriptedImage() {
        // Given
        var fake = new FakeModelProvider();
        var request = new ImageRequest("image-test", "A mountain");
        var image = new GeneratedImage("image/png", "aW1hZ2U=");
        fake.enqueueImage(image);

        // When
        var response = fake.generateImage(request);

        // Then
        assertThat(response).isEqualTo(image);
        assertThat(fake.imageRequests()).containsExactly(request);
    }
}
