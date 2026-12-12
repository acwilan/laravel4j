package io.github.acwilan.laravel4j.ai;

import java.util.ArrayList;
import java.util.List;

import static io.github.acwilan.laravel4j.ai.ModelProvider.Message;

/**
 * An application-owned, in-memory transcript. Keep one instance per conversation and pass it to
 * {@link Agent#run} on each turn. Applications can save a {@link #history()} snapshot and use it
 * to seed a conversation after restoring it.
 */
public final class Conversation {
    private final List<Message> messages;
    private boolean running;

    /** Creates an empty conversation. */
    public Conversation() {
        this(List.of());
    }

    /**
     * Creates a conversation with a copy of the supplied history.
     *
     * @param history messages in chronological order
     * @throws NullPointerException if the list or an element is null
     */
    public Conversation(List<Message> history) {
        messages = new ArrayList<>(List.copyOf(history));
    }

    /**
     * Takes a snapshot of the saved messages.
     *
     * @return immutable history in chronological order
     */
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
