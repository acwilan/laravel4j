package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class ExecutionContextTest {
    @Test
    void isolatesOverlappingRequestsAndExposesContextToListeners() throws Exception {
        // Given
        var overlap = new CyclicBarrier(2);
        var events = new EventBus();
        events.listen(String.class, trace -> {
            overlap.await(5, SECONDS);
            assertThat(ExecutionContext.current().get("trace")).contains(trace);
        });
        var router = new Router();
        router.get("/trace/{id}", request -> {
            assertThat(ExecutionContext.current().values()).isEmpty();
            String trace = request.pathParam("id");
            return ExecutionContext.current().with("trace", trace).call(() -> {
                events.dispatch(trace);
                return Response.text(200, ExecutionContext.current().get("trace").orElseThrow());
            });
        });

        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newHttpClient()) {
            var base = URI.create("http://127.0.0.1:" + app.port());

            // When
            var first = client.sendAsync(HttpRequest.newBuilder(base.resolve("/trace/first")).build(),
                    HttpResponse.BodyHandlers.ofString());
            var second = client.sendAsync(HttpRequest.newBuilder(base.resolve("/trace/second")).build(),
                    HttpResponse.BodyHandlers.ofString());

            // Then
            assertThat(first.get(10, SECONDS).body()).isEqualTo("first");
            assertThat(second.get(10, SECONDS).body()).isEqualTo("second");
        }
    }

    @Test
    void isolatesOverlappingJobsAndClearsContextOnWorkerReuse() throws Exception {
        // Given
        var overlap = new CyclicBarrier(2);
        var first = ExecutionContext.empty().with("trace", "first");
        var second = first.with("trace", "second");

        try (var executor = Executors.newFixedThreadPool(2)) {
            // When
            var firstResult = executor.submit(() -> runJob(first, "first", overlap));
            var secondResult = executor.submit(() -> runJob(second, "second", overlap));

            // Then
            assertThat(firstResult.get(10, SECONDS)).isEqualTo(ExecutionContext.empty());
            assertThat(secondResult.get(10, SECONDS)).isEqualTo(ExecutionContext.empty());
        }
    }

    @Test
    void restoresOuterContextAfterJobFailure() throws Exception {
        // Given
        var outer = ExecutionContext.empty().with("trace", "outer");
        var inner = outer.with("trace", "inner");
        var failure = new IllegalStateException("job failed");
        var job = inner.wrap(() -> {
            assertThat(ExecutionContext.current()).isEqualTo(inner);
            throw failure;
        });

        outer.call(() -> {
            // When
            var thrown = catchThrowable(job::run);

            // Then
            assertThat(thrown).isSameAs(failure);
            assertThat(ExecutionContext.current()).isEqualTo(outer);
            return null;
        });
        assertThat(ExecutionContext.current()).isEqualTo(ExecutionContext.empty());
    }

    private static ExecutionContext runJob(ExecutionContext context, String trace, CyclicBarrier overlap) {
        context.wrap(() -> {
            try {
                overlap.await(5, SECONDS);
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            assertThat(ExecutionContext.current().get("trace")).contains(trace);
        }).run();
        return ExecutionContext.current();
    }
}
