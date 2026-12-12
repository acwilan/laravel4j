package io.github.acwilan.laravel4j.ai;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * An in-memory provider for credential-free tests. Each operation consumes one response from its
 * own FIFO queue and records the request for assertions. An empty queue raises
 * {@link IllegalStateException} after recording the request. Start with a new fake for each
 * independent test.
 *
 * @see Agent
 */
public final class FakeModelProvider implements ModelProvider {
    private final Queue<Generation> generations = new ConcurrentLinkedQueue<>();
    private final Queue<List<String>> streams = new ConcurrentLinkedQueue<>();
    private final Queue<List<List<Double>>> embeddings = new ConcurrentLinkedQueue<>();
    private final Queue<GeneratedImage> images = new ConcurrentLinkedQueue<>();
    private final Queue<ImageRequest> imageRequests = new ConcurrentLinkedQueue<>();
    private final Queue<GenerationRequest> generationRequests = new ConcurrentLinkedQueue<>();
    private final Queue<GenerationRequest> streamRequests = new ConcurrentLinkedQueue<>();
    private final Queue<EmbeddingRequest> embeddingRequests = new ConcurrentLinkedQueue<>();

    /**
     * Appends a response to the generation queue.
     *
     * @param response assistant text and any scripted tool calls
     * @throws NullPointerException if the response is null
     */
    public void enqueueGeneration(Generation response) {
        generations.add(response);
    }

    /**
     * Appends a snapshot of the chunks for one streaming request.
     *
     * @param chunks text chunks in read order
     * @throws NullPointerException if the list or an element is null
     */
    public void enqueueStream(List<String> chunks) {
        streams.add(List.copyOf(chunks));
    }

    /**
     * Appends a snapshot of the vectors for one embedding request.
     *
     * @param vectors scripted vectors in input order
     * @throws NullPointerException if the list, a vector, or a component is null
     */
    public void enqueueEmbeddings(List<List<Double>> vectors) {
        embeddings.add(vectors.stream().map(List::copyOf).toList());
    }

    /**
     * Appends a response to the image queue.
     *
     * @param image scripted image response
     * @throws NullPointerException if the image is null
     */
    public void enqueueImage(GeneratedImage image) {
        images.add(image);
    }

    /**
     * Takes a snapshot of the recorded image requests.
     *
     * @return immutable snapshot in recording order
     */
    public List<ImageRequest> imageRequests() {
        return List.copyOf(imageRequests);
    }

    /**
     * Takes a snapshot of the recorded generation requests.
     *
     * @return immutable snapshot in recording order
     */
    public List<GenerationRequest> generationRequests() {
        return List.copyOf(generationRequests);
    }

    /**
     * Takes a snapshot of the recorded streaming requests.
     *
     * @return immutable snapshot in recording order
     */
    public List<GenerationRequest> streamRequests() {
        return List.copyOf(streamRequests);
    }

    /**
     * Takes a snapshot of the recorded embedding requests.
     *
     * @return immutable snapshot in recording order
     */
    public List<EmbeddingRequest> embeddingRequests() {
        return List.copyOf(embeddingRequests);
    }

    /** {@inheritDoc} */
    @Override
    public Set<Capability> capabilities() {
        return Set.copyOf(EnumSet.allOf(Capability.class));
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the generation queue is empty
     */
    @Override
    public Generation generate(GenerationRequest request) {
        generationRequests.add(request);
        return take(generations, "generation");
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the stream queue is empty
     */
    @Override
    public TextStream stream(GenerationRequest request) {
        if (request.schema() != null || !request.tools().isEmpty()) {
            throw new UnsupportedOperationException("Text streaming does not support schemas or tools");
        }
        streamRequests.add(request);
        var chunks = take(streams, "stream").iterator();
        return new TextStream() {
            private boolean closed;

            @Override
            public synchronized Optional<String> next() {
                return !closed && chunks.hasNext() ? Optional.of(chunks.next()) : Optional.empty();
            }

            @Override
            public synchronized void close() {
                closed = true;
            }
        };
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the embedding queue is empty
     */
    @Override
    public List<List<Double>> embed(String model, List<String> inputs) {
        embeddingRequests.add(new EmbeddingRequest(model, inputs));
        return take(embeddings, "embeddings");
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the image queue is empty
     */
    @Override
    public GeneratedImage generateImage(ImageRequest request) {
        imageRequests.add(request);
        return take(images, "image");
    }

    /**
     * A recorded embedding call with an immutable copy of its inputs.
     *
     * @param model model identifier supplied to the fake
     * @param inputs ordered input strings
     */
    public record EmbeddingRequest(String model, List<String> inputs) {
        /**
         * Records a model identifier and copies its input strings.
         *
         * @param model model identifier supplied to the fake
         * @param inputs ordered input strings
         * @throws NullPointerException if the input list or an element is null
         */
        public EmbeddingRequest {
            inputs = List.copyOf(inputs);
        }
    }

    private static <T> T take(Queue<T> responses, String operation) {
        T response = responses.poll();
        if (response == null) {
            throw new IllegalStateException("No fake response configured for " + operation);
        }
        return response;
    }
}
