package io.github.acwilan.laravel4j.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.acwilan.laravel4j.ai.ModelProvider.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class AgentTest {
    private static final Tool COUNT = new Tool("count", "Return a count", "{\"type\":\"object\"}");

    @Test
    void sendsOrderedHistoryAndPreservesJsonResultTypesAcrossTurns() throws Exception {
        // Given
        var fake = new FakeModelProvider();
        var system = new SystemMessage("Answer about counts.");
        var conversation = new Conversation(List.of(system));
        var first = new UserMessage("How many?");
        var second = new UserMessage("And the total?");
        var calls = new Generation("", List.of(
                new ToolCall("a", "count", "{\"number\":2}"),
                new ToolCall("b", "count", "{\"number\":3}")));
        var firstAnswer = new Generation("Two and three.", List.of());
        var secondAnswer = new Generation("Five.", List.of());
        fake.enqueueGeneration(calls);
        fake.enqueueGeneration(firstAnswer);
        fake.enqueueGeneration(secondAnswer);
        var tool = new Agent.RegisteredTool<>(COUNT, args -> Map.of("count", args.get("number").intValue()));
        var agent = new Agent(fake, "test", List.of(tool), 2);
        var resultA = new ToolResult("a", "{\"ok\":true,\"value\":{\"count\":2}}");
        var resultB = new ToolResult("b", "{\"ok\":true,\"value\":{\"count\":3}}");

        // When
        var firstTurn = agent.run(conversation, first);
        var secondTurn = agent.run(conversation, second);

        // Then
        assertThat(firstTurn).isEqualTo(new Agent.Turn(Agent.Status.COMPLETED, "Two and three."));
        assertThat(secondTurn).isEqualTo(new Agent.Turn(Agent.Status.COMPLETED, "Five."));
        assertThat(fake.generationRequests()).containsExactly(
                new GenerationRequest("test", List.of(system, first), List.of(COUNT), null),
                new GenerationRequest("test", List.of(system, first, calls, resultA, resultB), List.of(COUNT), null),
                new GenerationRequest("test", List.of(system, first, calls, resultA, resultB, firstAnswer, second),
                        List.of(COUNT), null));
        assertThat(conversation.history())
                .containsExactly(system, first, calls, resultA, resultB, firstAnswer, second, secondAnswer);
    }

    @Test
    void stopsAtTheStepLimitWithoutExecutingCallsFromTheFinalStep() throws Exception {
        // Given
        var fake = new FakeModelProvider();
        fake.enqueueGeneration(new Generation("", List.of(new ToolCall("a", "count", "{}"))));
        fake.enqueueGeneration(new Generation("", List.of(new ToolCall("b", "count", "{}"))));
        var executions = new AtomicInteger();
        var tool = new Agent.RegisteredTool<>(COUNT, args -> executions.incrementAndGet());
        var agent = new Agent(fake, "test", List.of(tool), 2);
        var conversation = new Conversation();

        // When
        var turn = agent.run(conversation, new UserMessage("Count."));

        // Then
        assertThat(turn.status()).isEqualTo(Agent.Status.STEP_LIMIT);
        assertThat(fake.generationRequests()).hasSize(2);
        assertThat(executions.get()).isEqualTo(1);
        assertThat(conversation.history().getLast())
                .isEqualTo(new ToolResult("b", "{\"ok\":false,\"error\":\"step_limit\"}"));
    }

    @Test
    void sendsSafeResultsForUnregisteredMalformedAndFailingCalls() throws Exception {
        // Given
        var fake = new FakeModelProvider();
        fake.enqueueGeneration(new Generation("", List.of(
                new ToolCall("a", "unregistered", "{}"),
                new ToolCall("b", "count", "{} private-argument"),
                new ToolCall("c", "count", "{}"))));
        fake.enqueueGeneration(new Generation("Count unavailable.", List.of()));
        var executions = new AtomicInteger();
        var tool = new Agent.RegisteredTool<>(COUNT, args -> {
            executions.incrementAndGet();
            throw new IllegalStateException("private-tool-details");
        });
        var agent = new Agent(fake, "test", List.of(tool), 2);

        // When
        var turn = agent.run(new Conversation(), new UserMessage("Count."));

        // Then
        assertThat(turn.status()).isEqualTo(Agent.Status.COMPLETED);
        assertThat(executions.get()).isEqualTo(1);
        assertThat(fake.generationRequests().getLast().messages().subList(2, 5)).containsExactly(
                new ToolResult("a", "{\"ok\":false,\"error\":\"unknown_tool\"}"),
                new ToolResult("b", "{\"ok\":false,\"error\":\"invalid_arguments\"}"),
                new ToolResult("c", "{\"ok\":false,\"error\":\"tool_failed\"}"));
    }

    @Test
    void returnsASafeProviderFailureAndLeavesHistoryIntact() throws Exception {
        // Given
        var fake = new FakeModelProvider();
        var previous = new SystemMessage("Answer about counts.");
        var conversation = new Conversation(List.of(previous));
        var agent = new Agent(fake, "test", List.of(), 2);

        // When
        var turn = agent.run(conversation, new UserMessage("Count."));

        // Then
        assertThat(turn).isEqualTo(new Agent.Turn(Agent.Status.PROVIDER_FAILED, "The model could not complete the turn."));
        assertThat(conversation.history()).containsExactly(previous);
    }

    @Test
    void recordsInterruptedCallsAndSkipsTheRemainingTools() {
        // Given
        var fake = new FakeModelProvider();
        fake.enqueueGeneration(new Generation("", List.of(
                new ToolCall("a", "count", "{}"), new ToolCall("b", "count", "{}"))));
        var executions = new AtomicInteger();
        var tool = new Agent.RegisteredTool<>(COUNT, args -> {
            executions.incrementAndGet();
            throw new InterruptedException();
        });
        var agent = new Agent(fake, "test", List.of(tool), 2);
        var conversation = new Conversation();

        // When
        var run = catchThrowable(
                () -> agent.run(conversation, new UserMessage("Count.")));

        // Then
        assertThat(run).isInstanceOf(InterruptedException.class);
        assertThat(executions.get()).isEqualTo(1);
        assertThat(conversation.history().subList(2, 4)).containsExactly(
                new ToolResult("a", "{\"ok\":false,\"error\":\"interrupted\"}"),
                new ToolResult("b", "{\"ok\":false,\"error\":\"interrupted\"}"));
    }
}
