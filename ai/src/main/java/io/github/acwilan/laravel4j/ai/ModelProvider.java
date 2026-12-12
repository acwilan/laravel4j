package io.github.acwilan.laravel4j.ai;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Provides model generation, streaming, embeddings, and image generation through caller-selected model identifiers.
 * Implement this interface to supply a different backend. Use {@link #capabilities()} to check supported
 * operations and input formats, then select a model that supports the options in the request.
 *
 * @see OpenAiModelProvider
 * @see FakeModelProvider
 */
public interface ModelProvider {
    /**
     * Describes the features available through this provider.
     *
     * @return supported capabilities
     */
    Set<Capability> capabilities();

    /**
     * Generates a complete answer or requests tool calls for the application to handle.
     *
     * @param request model, ordered messages, and optional tools and output schema
     * @return assistant text and any requested tool calls
     * @throws IOException if generation fails or the response cannot be decoded
     * @throws InterruptedException if waiting for the provider is interrupted
     */
    Generation generate(GenerationRequest request) throws IOException, InterruptedException;

    /**
     * Starts pull-based text generation. Use try-with-resources to close the stream, including when stopping early.
     *
     * @param request model and ordered messages with an empty tool list and no output schema
     * @return a stream of incremental text chunks
     * @throws UnsupportedOperationException if the request includes tools or an output schema
     * @throws IOException if the stream cannot be opened
     * @throws InterruptedException if waiting for the provider is interrupted
     */
    TextStream stream(GenerationRequest request) throws IOException, InterruptedException;

    /**
     * Computes one embedding vector for each input string.
     *
     * @param model provider-specific embedding model identifier
     * @param inputs strings to embed in request order
     * @return vectors in input order
     * @throws IOException if embedding fails or the response cannot be decoded
     * @throws InterruptedException if waiting for the provider is interrupted
     */
    List<List<Double>> embed(String model, List<String> inputs) throws IOException, InterruptedException;

    /**
     * Generates an image from a text prompt.
     *
     * @param request model and image prompt
     * @return image bytes encoded as Base64 with their media type
     * @throws IOException if image generation fails or the response cannot be decoded
     * @throws InterruptedException if waiting for the provider is interrupted
     */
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

    /**
     * An immutable generation request with ordered snapshots of its messages and tools.
     *
     * @param model nonblank provider-specific model identifier
     * @param messages nonempty message history in chronological order
     * @param tools tool definitions offered to the model, or an empty list
     * @param schema structured output schema, or null for unrestricted text
     */
    record GenerationRequest(String model, List<Message> messages, List<Tool> tools, Schema schema) {
        /**
         * Creates the record with the supplied values.
         *
         * @param model nonblank provider-specific model identifier
         * @param messages nonempty message history in chronological order
         * @param tools tool definitions offered to the model, or an empty list
         * @param schema structured output schema, or null for unrestricted text
         * @throws NullPointerException if a required value or list element is null
         * @throws IllegalArgumentException if the model is blank or the message list is empty
         */
        public GenerationRequest {
            Objects.requireNonNull(model, "model");
            messages = List.copyOf(messages);
            tools = List.copyOf(tools);
            if (model.isBlank() || messages.isEmpty()) {
                throw new IllegalArgumentException("Generation requires a model and at least one message");
            }
        }

        /**
         * Creates a request with one user message, no tools, and no output schema.
         *
         * @param model nonblank provider-specific model identifier
         * @param prompt user text
         * @throws NullPointerException if the model or prompt is null
         * @throws IllegalArgumentException if the model is blank
         */
        public GenerationRequest(String model, String prompt) {
            this(model, List.of(new UserMessage(prompt)), List.of(), null);
        }
    }

    /** An entry in the conversation passed to the model. */
    sealed interface Message permits SystemMessage, UserMessage, Generation, ToolResult {}

    /**
     * Instructions to the model for the conversation.
     *
     * @param text system instructions
     */
    record SystemMessage(String text) implements Message {
        /**
         * Creates the record with the supplied values.
         *
         * @param text system instructions
         * @throws NullPointerException if a required value or list element is null
         */
        public SystemMessage {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * User input with an immutable snapshot of any image attachments.
     *
     * @param text user text, which may be empty for an image-only prompt
     * @param images image URIs in attachment order, using HTTPS or data URLs supported by the selected model
     */
    record UserMessage(String text, List<URI> images) implements Message {
        /**
         * Creates the record with the supplied values.
         *
         * @param text user text, which may be empty for an image-only prompt
         * @param images image URIs in attachment order, using HTTPS or data URLs supported by the selected model
         * @throws NullPointerException if a required value or list element is null
         */
        public UserMessage {
            Objects.requireNonNull(text, "text");
            images = List.copyOf(images);
        }

        /**
         * Creates a user message with no image attachments.
         *
         * @param text user text
         * @throws NullPointerException if the text is null
         */
        public UserMessage(String text) {
            this(text, List.of());
        }
    }

    /**
     * A structured output schema sent to the model provider.
     *
     * @param name schema name sent to the provider
     * @param json serialized JSON Schema object
     */
    record Schema(String name, String json) {
        /**
         * Creates the record with the supplied values.
         *
         * @param name schema name sent to the provider
         * @param json serialized JSON Schema object
         * @throws NullPointerException if a required value or list element is null
         */
        public Schema {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(json, "json");
        }
    }

    /**
     * A tool definition offered to the model.
     *
     * @param name tool name used in model calls
     * @param description description of when and how to use the tool
     * @param parametersJson serialized JSON Schema object describing arguments
     */
    record Tool(String name, String description, String parametersJson) {
        /**
         * Creates the record with the supplied values.
         *
         * @param name tool name used in model calls
         * @param description description of when and how to use the tool
         * @param parametersJson serialized JSON Schema object describing arguments
         * @throws NullPointerException if a required value or list element is null
         */
        public Tool {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(parametersJson, "parametersJson");
        }
    }

    /**
     * A request from the model to invoke a tool.
     *
     * @param id identifier used to correlate the result with this call
     * @param name requested tool name
     * @param argumentsJson serialized tool arguments
     */
    record ToolCall(String id, String name, String argumentsJson) {
        /**
         * Creates the record with the supplied values.
         *
         * @param id identifier used to correlate the result with this call
         * @param name requested tool name
         * @param argumentsJson serialized tool arguments
         * @throws NullPointerException if a required value or list element is null
         */
        public ToolCall {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(argumentsJson, "argumentsJson");
        }
    }

    /**
     * The application result associated with a model tool call.
     *
     * @param callId identifier of the associated {@link ToolCall}
     * @param text result payload sent back to the model
     */
    record ToolResult(String callId, String text) implements Message {
        /**
         * Creates the record with the supplied values.
         *
         * @param callId identifier of the associated {@link ToolCall}
         * @param text result payload sent back to the model
         * @throws NullPointerException if a required value or list element is null
         */
        public ToolResult {
            Objects.requireNonNull(callId, "callId");
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * An assistant response with an immutable snapshot of its tool calls.
     *
     * @param text assistant text, which may be empty for a tool-only response or contain JSON for structured output
     * @param toolCalls calls requested by the model in response order
     */
    record Generation(String text, List<ToolCall> toolCalls) implements Message {
        /**
         * Creates the record with the supplied values.
         *
         * @param text assistant text, which may be empty for a tool-only response or contain JSON for structured output
         * @param toolCalls calls requested by the model in response order
         * @throws NullPointerException if a required value or list element is null
         */
        public Generation {
            Objects.requireNonNull(text, "text");
            toolCalls = List.copyOf(toolCalls);
        }
    }

    /**
     * A request for an image generated from a text prompt.
     *
     * @param model nonblank provider-specific image model identifier
     * @param prompt nonblank description of the image
     */
    record ImageRequest(String model, String prompt) {
        /**
         * Creates the record with the supplied values.
         *
         * @param model nonblank provider-specific image model identifier
         * @param prompt nonblank description of the image
         * @throws NullPointerException if a required value or list element is null
         * @throws IllegalArgumentException if the model or prompt is blank
         */
        public ImageRequest {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(prompt, "prompt");
            if (model.isBlank() || prompt.isBlank()) {
                throw new IllegalArgumentException("Image generation requires a model and prompt");
            }
        }
    }

    /**
     * An encoded image with its media type.
     *
     * @param mediaType media type of the image bytes
     * @param base64 Base64-encoded image bytes
     */
    record GeneratedImage(String mediaType, String base64) {
        /**
         * Creates the record with the supplied values.
         *
         * @param mediaType media type of the image bytes
         * @param base64 Base64-encoded image bytes
         * @throws NullPointerException if a required value or list element is null
         */
        public GeneratedImage {
            Objects.requireNonNull(mediaType, "mediaType");
            Objects.requireNonNull(base64, "base64");
        }
    }

    /** Single-reader, pull-based stream. Close to release resources or cancel an early read. */
    interface TextStream extends AutoCloseable {
        /**
         * Pulls the next available text chunk, waiting for it if necessary.
         *
         * @return the next chunk, or empty after completion or closure
         * @throws IOException if reading fails
         */
        Optional<String> next() throws IOException;

        /**
         * Closes the stream and releases provider resources.
         *
         * @throws IOException if closing fails
         */
        @Override
        void close() throws IOException;
    }
}
