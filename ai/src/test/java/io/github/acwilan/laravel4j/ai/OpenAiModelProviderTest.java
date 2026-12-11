package io.github.acwilan.laravel4j.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

import static io.github.acwilan.laravel4j.ai.ModelProvider.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiModelProviderTest {
    private final LinkedBlockingQueue<Request> requests = new LinkedBlockingQueue<>();
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private ModelProvider provider;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        provider = new OpenAiModelProvider(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/"),
                "test-key");
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsAPlainPrompt() throws Exception {
        // Given
        respond("chat/completions", 200, "application/json",
                """
                {"choices":[{"message":{"content":"Hello!"},"finish_reason":"stop"}]}
                """);

        // When
        var result = provider.generate(new GenerationRequest("chat", "Hello"));

        // Then
        assertThat(result).isEqualTo(new Generation("Hello!", List.of()));
        var sent = requests.remove();
        assertThat(sent.authorization()).isEqualTo("Bearer test-key");
        assertThat(sent.body().at("/model").asText()).isEqualTo("chat");
        assertThat(sent.body().at("/messages/0/content").asText()).isEqualTo("Hello");
    }

    @Test
    void sendsSchemasImagesAndToolDefinitionsAndReturnsToolCalls() throws Exception {
        // Given
        respond("chat/completions", 200, "application/json", """
                {"choices":[{"finish_reason":"tool_calls","message":{"content":null,"tool_calls":[
                  {"id":"call_1","type":"function","function":{"name":"lookup","arguments":"{}"}}
                ]}}]}
                """);
        var request = new GenerationRequest("chat",
                List.of(new SystemMessage("Describe the image"),
                        new UserMessage("What is this?", List.of(URI.create("https://example.test/photo.png")))),
                List.of(new Tool("lookup", "Look up the item", "{\"type\":\"object\"}")),
                new Schema("answer", "{\"type\":\"object\",\"additionalProperties\":false}"));

        // When
        var result = provider.generate(request);

        // Then
        assertThat(result.toolCalls()).containsExactly(new ToolCall("call_1", "lookup", "{}"));
        var sent = requests.remove().body();
        assertThat(sent.at("/messages/0/role").asText()).isEqualTo("system");
        assertThat(sent.at("/messages/1/content/1/image_url/url").asText())
                .isEqualTo("https://example.test/photo.png");
        assertThat(sent.at("/tools/0/function/parameters/type").asText()).isEqualTo("object");
        assertThat(sent.at("/response_format/json_schema/strict").asBoolean()).isTrue();
    }

    @Test
    void sendsToolResultsAndReturnsStructuredText() throws Exception {
        // Given
        respond("chat/completions", 200, "application/json", """
                {"choices":[{"finish_reason":"stop","message":{"content":"{\\"name\\":\\"pine\\"}"}}]}
                """);
        var call = new ToolCall("call_1", "lookup", "{}");
        var request = new GenerationRequest("chat", List.of(new UserMessage("What is this?"),
                new Generation("", List.of(call)), new ToolResult(call.id(), "pine")), List.of(),
                new Schema("answer", "{\"type\":\"object\"}"));

        // When
        var result = provider.generate(request);

        // Then
        assertThat(result.text()).isEqualTo("{\"name\":\"pine\"}");
        var sent = requests.remove().body();
        assertThat(sent.at("/messages/1/tool_calls/0/id").asText()).isEqualTo(call.id());
        assertThat(sent.at("/messages/2/tool_call_id").asText()).isEqualTo(call.id());
        assertThat(sent.at("/messages/2/content").asText()).isEqualTo("pine");
    }

    @Test
    void readsTextDeltasAndSkipsMetadata() throws Exception {
        // Given
        respond("chat/completions", 200, "text/event-stream", """
                : comment

                data: {"choices":[{"delta":{"role":"assistant"}}]}

                data: {"choices":[
                data: {"delta":{"content":"Héllo"}}]}

                data: {"choices":[{"delta":{"content":"!"}}]}

                data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                data: [DONE]

                """);

        // When
        try (var stream = provider.stream(new GenerationRequest("chat", "Say hello"))) {
            // Then
            assertThat(stream.next()).contains("Héllo");
            assertThat(stream.next()).contains("!");
            assertThat(stream.next()).isEmpty();
            assertThat(stream.next()).isEmpty();
        }
        assertThat(requests.remove().body().path("stream").asBoolean()).isTrue();
    }

    @Test
    void treatsTruncatedStreamsAsFailures() throws Exception {
        // Given
        respond("chat/completions", 200, "text/event-stream", """
                data: {"choices":[{"delta":{"content":"partial"}}]}

                """);

        // When
        try (var stream = provider.stream(new GenerationRequest("chat", "Hello"))) {
            // Then
            assertThat(stream.next()).contains("partial");
            assertThatThrownBy(stream::next).isInstanceOf(IOException.class).hasMessageContaining("completion marker");
            assertThat(stream.next()).isEmpty();
        }
    }

    @Test
    void rejectsSchemasAndToolsOnTextStreamsBeforeSending() {
        // Given
        var request = new GenerationRequest("chat", List.of(new UserMessage("Hello")),
                List.of(new Tool("lookup", "Look up an item", "{}")), null);

        // When / Then
        assertThatThrownBy(() -> provider.stream(request)).isInstanceOf(UnsupportedOperationException.class);
        assertThat(requests).isEmpty();
    }

    @Test
    void cancelsAnOpenStream() throws Exception {
        // Given
        respond("chat/completions", 200, "text/event-stream", """
                data: {"choices":[{"delta":{"content":"first"}}]}

                data: {"choices":[{"delta":{"content":"second"}}]}

                data: [DONE]

                """);
        var stream = provider.stream(new GenerationRequest("chat", "Hello"));
        assertThat(stream.next()).contains("first");

        // When
        stream.close();

        // Then
        assertThat(stream.next()).isEmpty();
        stream.close();
    }

    @Test
    void returnsEmbeddingsInInputOrder() throws Exception {
        // Given
        respond("embeddings", 200, "application/json", """
                {"data":[{"index":1,"embedding":[0.75]},{"index":0,"embedding":[0.25]}]}
                """);

        // When
        var vectors = provider.embed("embedding", List.of("first", "second"));

        // Then
        assertThat(vectors).containsExactly(List.of(0.25), List.of(0.75));
        assertThat(requests.remove().body().at("/input/1").asText()).isEqualTo("second");
    }

    @Test
    void returnsPngImageData() throws Exception {
        // Given
        respond("images/generations", 200, "application/json", """
                {"data":[{"b64_json":"aW1hZ2U="}]}
                """);

        // When
        var image = provider.generateImage(new ImageRequest("image-model", "A mountain"));

        // Then
        assertThat(image).isEqualTo(new GeneratedImage("image/png", "aW1hZ2U="));
        assertThat(requests.remove().body().at("/output_format").asText()).isEqualTo("png");
    }

    @Test
    void reportsProviderErrorsWithoutResponseContent() {
        // Given
        respond("chat/completions", 429, "application/json", "{\"error\":\"private content\"}");

        // When / Then
        assertThatThrownBy(() -> provider.generate(new GenerationRequest("chat", "Hello")))
                .isInstanceOf(IOException.class).hasMessage("OpenAI returned HTTP 429");
    }

    private void respond(String path, int status, String contentType, String body) {
        server.createContext("/v1/" + path, exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestHeaders().getFirst("Authorization"),
                        json.readTree(exchange.getRequestBody())));
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
    }

    private record Request(String authorization, JsonNode body) {}
}
