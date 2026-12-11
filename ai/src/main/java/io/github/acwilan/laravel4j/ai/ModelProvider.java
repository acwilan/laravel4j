package io.github.acwilan.laravel4j.ai;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Provider operations use caller-selected model identifiers. */
public interface ModelProvider {
    Set<Capability> capabilities();

    Generation generate(GenerationRequest request) throws IOException, InterruptedException;

    TextStream stream(GenerationRequest request) throws IOException, InterruptedException;

    List<List<Double>> embed(String model, List<String> inputs) throws IOException, InterruptedException;

    GeneratedImage generateImage(ImageRequest request) throws IOException, InterruptedException;

    enum Capability {
        GENERATION, TEXT_STREAMING, STRUCTURED_OUTPUT, TOOLS, TEXT_EMBEDDINGS, IMAGE_INPUT, IMAGE_GENERATION
    }

    record GenerationRequest(String model, List<Message> messages, List<Tool> tools, Schema schema) {
        public GenerationRequest {
            Objects.requireNonNull(model, "model");
            messages = List.copyOf(messages);
            tools = List.copyOf(tools);
            if (model.isBlank() || messages.isEmpty()) {
                throw new IllegalArgumentException("Generation requires a model and at least one message");
            }
        }

        public GenerationRequest(String model, String prompt) {
            this(model, List.of(new UserMessage(prompt)), List.of(), null);
        }
    }

    sealed interface Message permits SystemMessage, UserMessage, Generation, ToolResult {}

    record SystemMessage(String text) implements Message {
        public SystemMessage {
            Objects.requireNonNull(text, "text");
        }
    }

    /** Images may use HTTPS URLs or data URLs supported by the selected model. */
    record UserMessage(String text, List<URI> images) implements Message {
        public UserMessage {
            Objects.requireNonNull(text, "text");
            images = List.copyOf(images);
        }

        public UserMessage(String text) {
            this(text, List.of());
        }
    }

    /** A JSON Schema object and the name sent to the provider. */
    record Schema(String name, String json) {
        public Schema {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(json, "json");
        }
    }

    record Tool(String name, String description, String parametersJson) {
        public Tool {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(parametersJson, "parametersJson");
        }
    }

    record ToolCall(String id, String name, String argumentsJson) {
        public ToolCall {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(argumentsJson, "argumentsJson");
        }
    }

    record ToolResult(String callId, String text) implements Message {
        public ToolResult {
            Objects.requireNonNull(callId, "callId");
            Objects.requireNonNull(text, "text");
        }
    }

    /** Text contains the JSON document when a schema was requested and the model answered. */
    record Generation(String text, List<ToolCall> toolCalls) implements Message {
        public Generation {
            Objects.requireNonNull(text, "text");
            toolCalls = List.copyOf(toolCalls);
        }
    }

    record ImageRequest(String model, String prompt) {
        public ImageRequest {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(prompt, "prompt");
            if (model.isBlank() || prompt.isBlank()) {
                throw new IllegalArgumentException("Image generation requires a model and prompt");
            }
        }
    }

    record GeneratedImage(String mediaType, String base64) {
        public GeneratedImage {
            Objects.requireNonNull(mediaType, "mediaType");
            Objects.requireNonNull(base64, "base64");
        }
    }

    /** Single-reader, pull-based stream. Close to release resources or cancel an early read. */
    interface TextStream extends AutoCloseable {
        /** Empty indicates the stream has completed or been closed. */
        Optional<String> next() throws IOException;

        @Override
        void close() throws IOException;
    }
}
