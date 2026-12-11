package io.github.acwilan.laravel4j.ai;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Scripts one response per operation in FIFO order and records calls for assertions. */
public final class FakeModelProvider implements ModelProvider {
    private final Queue<Generation> generations = new ConcurrentLinkedQueue<>();
    private final Queue<List<String>> streams = new ConcurrentLinkedQueue<>();
    private final Queue<List<List<Double>>> embeddings = new ConcurrentLinkedQueue<>();
    private final Queue<GeneratedImage> images = new ConcurrentLinkedQueue<>();
    private final Queue<ImageRequest> imageRequests = new ConcurrentLinkedQueue<>();
    private final Queue<GenerationRequest> generationRequests = new ConcurrentLinkedQueue<>();
    private final Queue<GenerationRequest> streamRequests = new ConcurrentLinkedQueue<>();
    private final Queue<EmbeddingRequest> embeddingRequests = new ConcurrentLinkedQueue<>();

    /** Queues the next generation response. */
    public void enqueueGeneration(Generation response) {
        generations.add(response);
    }

    /** Queues chunks for the next streaming response. */
    public void enqueueStream(List<String> chunks) {
        streams.add(List.copyOf(chunks));
    }

    /** Queues the vectors for the next embedding response. */
    public void enqueueEmbeddings(List<List<Double>> vectors) {
        embeddings.add(vectors.stream().map(List::copyOf).toList());
    }

    /** Queues the next image response. */
    public void enqueueImage(GeneratedImage image) {
        images.add(image);
    }

    /** Returns the recorded image requests. */
    public List<ImageRequest> imageRequests() {
        return List.copyOf(imageRequests);
    }

    /** Returns the recorded generation requests. */
    public List<GenerationRequest> generationRequests() {
        return List.copyOf(generationRequests);
    }

    /** Returns the recorded streaming requests. */
    public List<GenerationRequest> streamRequests() {
        return List.copyOf(streamRequests);
    }

    /** Returns the recorded embedding requests. */
    public List<EmbeddingRequest> embeddingRequests() {
        return List.copyOf(embeddingRequests);
    }

    /** {@inheritDoc} */
    @Override
    public Set<Capability> capabilities() {
        return Set.copyOf(EnumSet.allOf(Capability.class));
    }

    /** {@inheritDoc} */
    @Override
    public Generation generate(GenerationRequest request) {
        generationRequests.add(request);
        return take(generations, "generation");
    }

    /** {@inheritDoc} */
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

    /** {@inheritDoc} */
    @Override
    public List<List<Double>> embed(String model, List<String> inputs) {
        embeddingRequests.add(new EmbeddingRequest(model, inputs));
        return take(embeddings, "embeddings");
    }

    /** {@inheritDoc} */
    @Override
    public GeneratedImage generateImage(ImageRequest request) {
        imageRequests.add(request);
        return take(images, "image");
    }

    /** A recorded embedding call and its inputs. */
    public record EmbeddingRequest(String model, List<String> inputs) {
        /** Makes an immutable copy of the embedding inputs. */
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
