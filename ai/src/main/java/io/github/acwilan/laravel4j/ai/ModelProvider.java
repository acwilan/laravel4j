package io.github.acwilan.laravel4j.ai;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Provider operations use caller-selected model identifiers. */
public interface ModelProvider {
    /** Returns the operations and input types supported by this provider. */
    Set<Capability> capabilities();

    /** Generates a complete model response. */
    Generation generate(GenerationRequest request) throws IOException, InterruptedException;

    /** Starts a stream of model output. */
    TextStream stream(GenerationRequest request) throws IOException, InterruptedException;

    /** Computes embedding vectors for the supplied inputs. */
    List<List<Double>> embed(String model, List<String> inputs) throws IOException, InterruptedException;

    /** Generates an image from a text prompt. */
    GeneratedImage generateImage(ImageRequest request) throws IOException, InterruptedException;

    /** An operation or input format a provider can support. */
    enum Capability {
        /** Complete model responses. */
        GENERATION,
        /** Incremental text output. */
        TEXT_STREAMING,
        /** Responses constrained by a schema. */
        STRUCTURED_OUTPUT,
        /** Tool calls and their results. */
        TOOLS,
        /** Vector embeddings for text input. */
        TEXT_EMBEDDINGS,
        /** Images in generation input. */
        IMAGE_INPUT,
        /** Images as model output. */
        IMAGE_GENERATION
    }

    /** The model, conversation and optional tool and schema settings for a generation call. */
    record GenerationRequest(String model, List<Message> messages, List<Tool> tools, Schema schema) {
        /** Validates the model and copies the request lists. */
        public GenerationRequest {
            Objects.requireNonNull(model, "model");
            messages = List.copyOf(messages);
            tools = List.copyOf(tools);
            if (model.isBlank() || messages.isEmpty()) {
                throw new IllegalArgumentException("Generation requires a model and at least one message");
            }
        }

        /** Creates a text-only request with one user prompt. */
        public GenerationRequest(String model, String prompt) {
            this(model, List.of(new UserMessage(prompt)), List.of(), null);
        }
    }

    /** An entry in the conversation passed to the model. */
    sealed interface Message permits SystemMessage, UserMessage, Generation, ToolResult {}

    /** Instructions to the model for the conversation. */
    record SystemMessage(String text) implements Message {
        /** Validates the system instructions. */
        public SystemMessage {
            Objects.requireNonNull(text, "text");
        }
    }

    /** Images may use HTTPS URLs or data URLs supported by the selected model. */
    record UserMessage(String text, List<URI> images) implements Message {
        /** Validates the user message and copies its image attachments. */
        public UserMessage {
            Objects.requireNonNull(text, "text");
            images = List.copyOf(images);
        }

        /** Creates a user message with text alone. */
        public UserMessage(String text) {
            this(text, List.of());
        }
    }

    /** A JSON Schema object and the name sent to the provider. */
    record Schema(String name, String json) {
        /** Validates the name and JSON schema for structured output. */
        public Schema {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(json, "json");
        }
    }

    /** A tool offered to the model with its argument schema. */
    record Tool(String name, String description, String parametersJson) {
        /** Validates the tool name, description and schema. */
        public Tool {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(parametersJson, "parametersJson");
        }
    }

    /** A request from the model to invoke a tool. */
    record ToolCall(String id, String name, String argumentsJson) {
        /** Validates the call ID, tool name and serialized arguments. */
        public ToolCall {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(argumentsJson, "argumentsJson");
        }
    }

    /** The application result associated with a model tool call. */
    record ToolResult(String callId, String text) implements Message {
        /** Validates the tool call ID and result text. */
        public ToolResult {
            Objects.requireNonNull(callId, "callId");
            Objects.requireNonNull(text, "text");
        }
    }

    /** Text contains the JSON document when a schema was requested and the model answered. */
    record Generation(String text, List<ToolCall> toolCalls) implements Message {
        /** Copies the model response’s tool calls. */
        public Generation {
            Objects.requireNonNull(text, "text");
            toolCalls = List.copyOf(toolCalls);
        }
    }

    /** A request for an image generated from a text prompt. */
    record ImageRequest(String model, String prompt) {
        /** Validates the image model and prompt. */
        public ImageRequest {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(prompt, "prompt");
            if (model.isBlank() || prompt.isBlank()) {
                throw new IllegalArgumentException("Image generation requires a model and prompt");
            }
        }
    }

    /** An encoded image with its media type. */
    record GeneratedImage(String mediaType, String base64) {
        /** Validates the media type and encoded image. */
        public GeneratedImage {
            Objects.requireNonNull(mediaType, "mediaType");
            Objects.requireNonNull(base64, "base64");
        }
    }

    /** Single-reader, pull-based stream. Close to release resources or cancel an early read. */
    interface TextStream extends AutoCloseable {
        /** Empty indicates the stream has completed or been closed. */
        Optional<String> next() throws IOException;

        /** Releases any resources owned by the provider. */
        @Override
        void close() throws IOException;
    }
}
