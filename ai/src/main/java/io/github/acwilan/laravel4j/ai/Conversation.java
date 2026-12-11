package io.github.acwilan.laravel4j.ai;

import java.util.ArrayList;
import java.util.List;

import static io.github.acwilan.laravel4j.ai.ModelProvider.Message;

/** An application-owned, in-memory transcript. Use one instance per conversation. */
public final class Conversation {
    private final List<Message> messages;
    private boolean running;

    /** Creates an empty conversation. */
    public Conversation() {
        this(List.of());
    }

    /** Creates a conversation seeded with the supplied history. */
    public Conversation(List<Message> history) {
        messages = new ArrayList<>(List.copyOf(history));
    }

    /** Returns an immutable snapshot of the conversation history. */
    public synchronized List<Message> history() {
        return List.copyOf(messages);
    }

    void beginTurn() {
        if (running) {
            throw new IllegalStateException("A conversation turn is already running");
        }
        running = true;
    }

    void endTurn() {
        running = false;
    }

    void append(List<Message> messages) {
        this.messages.addAll(messages);
    }
}
