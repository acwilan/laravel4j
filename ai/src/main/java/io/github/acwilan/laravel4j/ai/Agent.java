package io.github.acwilan.laravel4j.ai;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.github.acwilan.laravel4j.ai.ModelProvider.*;

/**
 * Runs a model turn with the tools explicitly registered for this agent. Reuse a {@link Conversation}
 * across turns to send the accumulated history to the model.
 *
 * {@snippet :
 * var provider = new FakeModelProvider();
 * provider.enqueueGeneration(new ModelProvider.Generation("Hello!", List.of()));
 * var agent = new Agent(provider, "test-model", List.of(), 1);
 * var conversation = new Conversation();
 * var turn = agent.run(conversation, new ModelProvider.UserMessage("Say hello"));
 * }
 */
public final class Agent {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final ModelProvider provider;
    private final String model;
    private final Map<String, RegisteredTool<?>> tools;
    private final List<Tool> definitions;
    private final int maxSteps;

    /**
     * Creates an agent and snapshots its tool registrations in registration order.
     *
     * @param provider backend used to generate responses
     * @param model nonblank model identifier understood by the provider
     * @param tools tools available to the model, or an empty list
     * @param maxSteps maximum provider calls per turn, including the initial request
     * @throws IllegalArgumentException if the model is blank, the limit is below one,
     *         or a tool name is blank or duplicated
     * @throws NullPointerException if the provider, model, tool list, or a tool is null
     */
    public Agent(ModelProvider provider, String model, List<RegisteredTool<?>> tools, int maxSteps) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.model = Objects.requireNonNull(model, "model");
        if (model.isBlank() || maxSteps < 1) {
            throw new IllegalArgumentException("An agent requires a model and a positive step limit");
        }
        Map<String, RegisteredTool<?>> registered = new LinkedHashMap<>();
        for (RegisteredTool<?> tool : tools) {
            String name = tool.definition().name();
            if (name.isBlank() || registered.putIfAbsent(name, tool) != null) {
                throw new IllegalArgumentException("Agent tool names must be nonblank and unique");
            }
        }
        this.tools = Map.copyOf(registered);
        this.definitions = registered.values().stream().map(tool -> tool.definition()).toList();
        this.maxSteps = maxSteps;
    }

    /**
     * Runs a turn and saves completed message batches to the conversation. Turns on the same conversation
     * are serialized. Each batch with tool calls includes a result for every call. Unknown tools, invalid
     * arguments, and handler failures become error results. Tool calls on the final step are recorded as
     * failures without running handlers. A provider failure leaves previously saved batches available.
     *
     * @param conversation application-owned history to read and update
     * @param prompt user message that starts the turn
     * @return completion text or a diagnostic for the step limit or provider failure
     * @throws InterruptedException if generation or a tool handler is interrupted. A handler interruption
     *         records interrupted results for that call and remaining calls in the batch before propagating
     * @throws IllegalStateException if a callback attempts a nested turn on the same conversation
     * @throws NullPointerException if the conversation or prompt is null
     */
    public Turn run(Conversation conversation, UserMessage prompt) throws InterruptedException {
        Objects.requireNonNull(prompt, "prompt");
        synchronized (conversation) {
            conversation.beginTurn();
            try {
                return runTurn(conversation, prompt);
            } finally {
                conversation.endTurn();
            }
        }
    }

    /**
     * A tool definition paired with the application code that executes it.
     *
     * @param <R> handler result type
     * @param definition tool metadata and argument schema sent to the model
     * @param handler application callback invoked for a matching call
     */
    public record RegisteredTool<R>(Tool definition, ToolHandler<R> handler) {
        /**
         * Creates a tool registration.
         *
         * @param definition tool metadata and argument schema sent to the model
         * @param handler application callback invoked for a matching call
         * @throws NullPointerException if either argument is null
         */
        public RegisteredTool {
            Objects.requireNonNull(definition, "definition");
            Objects.requireNonNull(handler, "handler");
        }
    }

    /**
     * Executes an application tool with a decoded JSON object. Validate argument fields and enforce any
     * application rules inside the handler. The agent checks that the arguments decode to a JSON object.
     *
     * @param <R> result type serializable as JSON
     */
    @FunctionalInterface
    public interface ToolHandler<R> {
        /**
         * Executes the tool.
         *
         * @param arguments decoded JSON object supplied by the model
         * @return value to serialize into the tool result
         * @throws InterruptedException to interrupt the turn
         * @throws Exception if the tool fails. Other exceptions become an error result for the model
         */
        R execute(JsonNode arguments) throws Exception;
    }

    /** The outcome of an agent turn. */
    public enum Status {
        /** The model completed the turn. */
        COMPLETED,
        /** The turn reached the configured step limit. */
        STEP_LIMIT,
        /** The model provider failed during the turn. */
        PROVIDER_FAILED
    }

    /**
     * The outcome of an agent turn.
     *
     * @param status reason the turn ended
     * @param text assistant text on completion, or a diagnostic for other outcomes
     */
    public record Turn(Status status, String text) {}

    private Turn runTurn(Conversation conversation, UserMessage prompt) throws InterruptedException {
        for (int step = 0; step < maxSteps; step++) {
            List<Message> messages = new ArrayList<>(conversation.history());
            if (step == 0) {
                messages.add(prompt);
            }
            Generation response;
            try {
                response = Objects.requireNonNull(provider.generate(
                        new GenerationRequest(model, messages, definitions, null)));
            } catch (IOException | RuntimeException failure) {
                return providerFailure();
            }
            if (response.toolCalls().stream().anyMatch(call -> call.id().isBlank())
                    || response.toolCalls().stream().map(ToolCall::id).distinct().count()
                    != response.toolCalls().size()) {
                return providerFailure();
            }

            List<Message> batch = new ArrayList<>();
            if (step == 0) {
                batch.add(prompt);
            }
            batch.add(response);
            if (response.toolCalls().isEmpty()) {
                conversation.append(batch);
                return new Turn(Status.COMPLETED, response.text());
            }

            boolean finalStep = step == maxSteps - 1;
            appendToolResults(conversation, batch, response.toolCalls(), finalStep);
        }
        return new Turn(Status.STEP_LIMIT, "The agent reached its step limit.");
    }

    private void appendToolResults(Conversation conversation, List<Message> batch, List<ToolCall> calls,
                                   boolean finalStep) throws InterruptedException {
        InterruptedException interruption = null;
        for (ToolCall call : calls) {
            if (finalStep || interruption != null) {
                batch.add(failed(call, finalStep ? "step_limit" : "interrupted"));
                continue;
            }
            try {
                batch.add(execute(call));
            } catch (InterruptedException cancelled) {
                interruption = cancelled;
                batch.add(failed(call, "interrupted"));
            }
        }
        conversation.append(batch);
        if (interruption != null) {
            throw interruption;
        }
    }

    private ToolResult execute(ToolCall call) throws InterruptedException {
        RegisteredTool<?> tool = tools.get(call.name());
        if (tool == null) {
            return failed(call, "unknown_tool");
        }
        JsonNode arguments;
        try {
            arguments = JSON.readTree(call.argumentsJson());
            if (arguments == null || !arguments.isObject()) {
                return failed(call, "invalid_arguments");
            }
        } catch (IOException failure) {
            return failed(call, "invalid_arguments");
        }
        try {
            var result = JSON.createObjectNode().put("ok", true);
            result.set("value", JSON.valueToTree(tool.handler().execute(arguments)));
            return new ToolResult(call.id(), result.toString());
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception failure) {
            return failed(call, "tool_failed");
        }
    }

    private static ToolResult failed(ToolCall call, String code) {
        return new ToolResult(call.id(), JSON.createObjectNode().put("ok", false)
                .put("error", code).toString());
    }

    private static Turn providerFailure() {
        return new Turn(Status.PROVIDER_FAILED, "The model could not complete the turn.");
    }
}
