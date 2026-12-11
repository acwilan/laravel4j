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

/** Runs a conversation turn with only the tools explicitly registered for this agent. */
public final class Agent {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final ModelProvider provider;
    private final String model;
    private final Map<String, RegisteredTool<?>> tools;
    private final List<Tool> definitions;
    private final int maxSteps;

    /** Configures an agent with a model identifier, registered tools and a per-turn step limit. */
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

    /** Runs a turn and updates the supplied conversation history. */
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

    /** A tool definition paired with its application handler. */
    public record RegisteredTool<R>(Tool definition, ToolHandler<R> handler) {
        /** Validates the tool definition and handler. */
        public RegisteredTool {
            Objects.requireNonNull(definition, "definition");
            Objects.requireNonNull(handler, "handler");
        }
    }

    /** Executes a tool with decoded arguments. */
    @FunctionalInterface
    public interface ToolHandler<R> {
        /** Returns the result of executing the tool. */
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

    /** An agent turn outcome and any returned text. */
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
