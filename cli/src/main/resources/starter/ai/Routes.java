package example.app;

import io.github.acwilan.laravel4j.ai.Agent;
import io.github.acwilan.laravel4j.ai.Conversation;
import io.github.acwilan.laravel4j.ai.FakeModelProvider;
import io.github.acwilan.laravel4j.ai.ModelProvider.Generation;
import io.github.acwilan.laravel4j.ai.ModelProvider.UserMessage;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;

import java.util.List;
import java.util.Map;

/** Registers a demo endpoint that runs an agent with a scripted {@link FakeModelProvider}. */
final class Routes {
    private Routes() {
    }

    static void register(Router router) {
        router.get("/api/demo", request -> demo());
    }

    private static Response demo() throws InterruptedException {
        var provider = new FakeModelProvider();
        provider.enqueueGeneration(new Generation("Pick one task and define its next action.", List.of()));

        var agent = new Agent(provider, "demo-model", List.of(), 1);
        var prompt = new UserMessage("What should I do next?");
        var turn = agent.run(new Conversation(), prompt);
        if (turn.status() != Agent.Status.COMPLETED) {
            return Response.json(500, Map.of("error", turn.text()));
        }
        return Response.json(200, Map.of("prompt", prompt.text(), "reply", turn.text()));
    }
}
