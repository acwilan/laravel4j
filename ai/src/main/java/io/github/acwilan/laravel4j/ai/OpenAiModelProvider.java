package io.github.acwilan.laravel4j.ai;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * An opt-in adapter for OpenAI Chat Completions, Embeddings, and Images.
 * The application supplies credentials and selects a model for each request.
 * HTTP status and JSON decoding errors omit the provider response body.
 *
 * @see ModelProvider
 */
public final class OpenAiModelProvider implements ModelProvider {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<Capability> CAPABILITIES = Set.of(Capability.GENERATION,
            Capability.TEXT_STREAMING, Capability.STRUCTURED_OUTPUT, Capability.TOOLS,
            Capability.TEXT_EMBEDDINGS, Capability.IMAGE_INPUT, Capability.IMAGE_GENERATION);

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final URI baseUri;
    private final String apiKey;

    /**
     * Creates an adapter for the OpenAI API. Supply the key from application configuration.
     *
     * @param apiKey nonblank API key sent as a bearer credential
     * @throws IllegalArgumentException if the key is null or blank
     */
    public OpenAiModelProvider(String apiKey) {
        this(URI.create("https://api.openai.com/v1/"), apiKey);
    }

    OpenAiModelProvider(URI baseUri, String apiKey) {
        this.baseUri = Objects.requireNonNull(baseUri, "baseUri");
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("An OpenAI API key is required");
        }
        this.apiKey = apiKey;
    }

    /** {@inheritDoc} */
    @Override
    public Set<Capability> capabilities() {
        return CAPABILITIES;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Tool definitions and output schemas must contain JSON objects. Structured answers
     * are checked for JSON syntax and returned as text. A refusal, content filter, or
     * exhausted output limit is reported as an {@link IOException}.
     */
    @Override
    public Generation generate(GenerationRequest request) throws IOException, InterruptedException {
        JsonNode choice = firstChoice(postJson("chat/completions", chatBody(request)));
        JsonNode message = choice.path("message");
        if (!message.isObject() || !message.path("refusal").asText("").isEmpty()) {
            throw new IOException("OpenAI did not return an assistant answer");
        }
        checkFinishReason(choice);
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode call : message.path("tool_calls")) {
            JsonNode function = call.path("function");
            calls.add(new ToolCall(requiredText(call, "id"), requiredText(function, "name"),
                    requiredText(function, "arguments")));
        }
        String answer = message.path("content").asText("");
        if (request.schema() != null && (calls.isEmpty() || !answer.isBlank())) {
            parse(answer);
        }
        if (!message.path("content").isTextual() && calls.isEmpty()) {
            throw new IOException("OpenAI returned neither text nor tool calls");
        }
        return new Generation(answer, calls);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The stream reads text deltas from server-sent events. A stream that ends
     * before its completion marker fails with an {@link IOException} when read.
     */
    @Override
    public TextStream stream(GenerationRequest request) throws IOException, InterruptedException {
        if (request.schema() != null || !request.tools().isEmpty()) {
            throw new UnsupportedOperationException("Text streaming does not support schemas or tools");
        }
        HttpResponse<InputStream> response = client.send(
                post("chat/completions", chatBody(request).put("stream", true), "text/event-stream"),
                HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            try (var body = response.body()) {
                checkStatus(response.statusCode());
            }
        }
        return new OpenAiTextStream(response.body());
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalArgumentException if the model is null or blank or the input list is empty
     * @throws NullPointerException if the input list or an element is null
     */
    @Override
    public List<List<Double>> embed(String model, List<String> inputs) throws IOException, InterruptedException {
        inputs = List.copyOf(inputs);
        if (model == null || model.isBlank() || inputs.isEmpty()) {
            throw new IllegalArgumentException("Embeddings require a model and at least one input");
        }
        ObjectNode body = JSON.createObjectNode().put("model", model).put("encoding_format", "float");
        body.set("input", JSON.valueToTree(inputs));
        JsonNode data = postJson("embeddings", body).path("data");
        if (!data.isArray() || data.size() != inputs.size()) {
            throw new IOException("Unexpected OpenAI embedding count");
        }
        List<List<Double>> vectors = new ArrayList<>(Collections.nCopies(inputs.size(), null));
        for (JsonNode item : data) {
            JsonNode indexNode = item.path("index");
            JsonNode embedding = item.path("embedding");
            int index = indexNode.asInt(-1);
            if (!indexNode.isIntegralNumber() || !indexNode.canConvertToInt() || index < 0
                    || index >= vectors.size() || vectors.get(index) != null || !embedding.isArray()
                    || embedding.isEmpty()) {
                throw new IOException("Invalid OpenAI embedding response");
            }
            List<Double> vector = new ArrayList<>();
            for (JsonNode value : embedding) {
                if (!value.isNumber() || !Double.isFinite(value.doubleValue())) {
                    throw new IOException("Invalid OpenAI embedding value");
                }
                vector.add(value.doubleValue());
            }
            vectors.set(index, List.copyOf(vector));
        }
        return List.copyOf(vectors);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Requests one PNG image and verifies that the response contains nonempty Base64-decoded data.
     */
    @Override
    public GeneratedImage generateImage(ImageRequest request) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode().put("model", request.model())
                .put("prompt", request.prompt()).put("output_format", "png").put("n", 1);
        JsonNode item = postJson("images/generations", body).path("data").path(0);
        String base64 = requiredText(item, "b64_json");
        try {
            if (Base64.getDecoder().decode(base64).length > 0) {
                return new GeneratedImage("image/png", base64);
            }
        } catch (IllegalArgumentException ignored) {
            // Provider response contents are omitted from errors.
        }
        throw new IOException("Invalid OpenAI image payload");
    }

    private HttpRequest post(String path, ObjectNode body, String accept) {
        return HttpRequest.newBuilder(baseUri.resolve(path))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
    }

    private JsonNode postJson(String path, ObjectNode body) throws IOException, InterruptedException {
        var response = client.send(post(path, body, "application/json"), HttpResponse.BodyHandlers.ofString());
        checkStatus(response.statusCode());
        return parse(response.body());
    }

    private static ObjectNode chatBody(GenerationRequest request) throws IOException {
        ObjectNode body = JSON.createObjectNode().put("model", request.model());
        var messages = body.putArray("messages");
        for (Message message : request.messages()) {
            ObjectNode node = messages.addObject();
            switch (message) {
                case SystemMessage system -> node.put("role", "system").put("content", system.text());
                case UserMessage user -> writeUser(node, user);
                case Generation previous -> writeAssistant(node, previous);
                case ToolResult result -> node.put("role", "tool").put("tool_call_id", result.callId())
                        .put("content", result.text());
            }
        }
        if (!request.tools().isEmpty()) {
            var tools = body.putArray("tools");
            for (Tool tool : request.tools()) {
                tools.addObject().put("type", "function").putObject("function")
                        .put("name", tool.name()).put("description", tool.description())
                        .set("parameters", schemaObject(tool.parametersJson()));
            }
        }
        if (request.schema() != null) {
            Schema schema = request.schema();
            body.putObject("response_format").put("type", "json_schema").putObject("json_schema")
                    .put("name", schema.name()).put("strict", true).set("schema", schemaObject(schema.json()));
        }
        return body;
    }

    private static void writeUser(ObjectNode node, UserMessage user) {
        node.put("role", "user");
        if (user.images().isEmpty()) {
            node.put("content", user.text());
            return;
        }
        var parts = node.putArray("content");
        if (!user.text().isEmpty()) {
            parts.addObject().put("type", "text").put("text", user.text());
        }
        for (URI image : user.images()) {
            parts.addObject().put("type", "image_url").putObject("image_url").put("url", image.toString());
        }
    }

    private static void writeAssistant(ObjectNode node, Generation previous) {
        node.put("role", "assistant").put("content", previous.text());
        if (!previous.toolCalls().isEmpty()) {
            var calls = node.putArray("tool_calls");
            for (ToolCall call : previous.toolCalls()) {
                calls.addObject().put("id", call.id()).put("type", "function").putObject("function")
                        .put("name", call.name()).put("arguments", call.argumentsJson());
            }
        }
    }

    private static JsonNode schemaObject(String json) throws IOException {
        JsonNode schema = parse(json);
        if (!schema.isObject()) {
            throw new IOException("Expected a JSON Schema object");
        }
        return schema;
    }

    private static JsonNode parse(String text) throws IOException {
        try {
            JsonNode node = JSON.readTree(text);
            if (node != null && !node.isMissingNode()) {
                return node;
            }
        } catch (IOException ignored) {
            // Parser exceptions can include request or response content.
        }
        throw new IOException("Invalid AI JSON");
    }

    private static String requiredText(JsonNode node, String field) throws IOException {
        if (!node.path(field).isTextual()) {
            throw new IOException("Missing OpenAI response field " + field);
        }
        return node.path(field).textValue();
    }

    private static JsonNode firstChoice(JsonNode response) throws IOException {
        JsonNode choice = response.path("choices").path(0);
        if (!choice.isObject()) {
            throw new IOException("Missing OpenAI completion choice");
        }
        return choice;
    }

    private static void checkFinishReason(JsonNode choice) throws IOException {
        switch (choice.path("finish_reason").asText("")) {
            case "length" -> throw new IOException("OpenAI stopped at the model output limit");
            case "content_filter" -> throw new IOException("OpenAI filtered the completion");
            default -> { }
        }
    }

    private static void checkStatus(int status) throws IOException {
        if (status < 200 || status >= 300) {
            throw new IOException("OpenAI returned HTTP " + status);
        }
    }

    /** Decodes streaming model text from the provider response. */
    private static final class OpenAiTextStream implements TextStream {
        private final InputStream body;
        private final BufferedReader reader;
        private final AtomicBoolean closed = new AtomicBoolean();

        private OpenAiTextStream(InputStream body) {
            this.body = body;
            reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        }

        @Override
        public Optional<String> next() throws IOException {
            try {
                while (!closed.get()) {
                    String event = readEvent();
                    if (closed.get()) {
                        return Optional.empty();
                    }
                    if ("[DONE]".equals(event)) {
                        break;
                    }
                    JsonNode choice = firstChoice(parse(event));
                    checkFinishReason(choice);
                    JsonNode delta = choice.path("delta");
                    if (!delta.path("refusal").asText("").isEmpty() || delta.hasNonNull("tool_calls")) {
                        throw new IOException("OpenAI did not return a text completion");
                    }
                    String text = delta.path("content").asText("");
                    if (!text.isEmpty()) {
                        return Optional.of(text);
                    }
                }
            } catch (IOException failure) {
                if (closed.get()) {
                    return Optional.empty();
                }
                try {
                    close();
                } catch (IOException closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
                throw failure;
            }
            close();
            return Optional.empty();
        }

        @Override
        public void close() throws IOException {
            if (closed.compareAndSet(false, true)) {
                body.close();
            }
        }

        private String readEvent() throws IOException {
            StringBuilder data = new StringBuilder();
            for (String line; (line = reader.readLine()) != null;) {
                if (line.isEmpty() && !data.isEmpty()) {
                    return data.toString();
                }
                if (line.startsWith("data:")) {
                    if (!data.isEmpty()) {
                        data.append('\n');
                    }
                    String value = line.substring("data:".length());
                    data.append(value.startsWith(" ") ? value.substring(1) : value);
                }
            }
            throw new IOException("OpenAI stream ended before its completion marker");
        }
    }
}
