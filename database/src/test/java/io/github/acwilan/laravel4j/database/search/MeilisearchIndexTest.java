package io.github.acwilan.laravel4j.database.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MeilisearchIndexTest {
    private record Request(String method, String target, String authorization, JsonNode body) {}
    private record Response(int status, String body) {}

    private final ObjectMapper json = new ObjectMapper();
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private HttpClient http;
    private MeilisearchIndex index;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/meili", exchange -> {
            try (exchange) {
                byte[] body = exchange.getRequestBody().readAllBytes();
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders().getFirst("Authorization"), json.readTree(body)));
                var response = responses.remove();
                byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(response.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        http = HttpClient.newHttpClient();
        index = new MeilisearchIndex(http, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/meili/"),
                "articles", "test-key", Duration.ofSeconds(5));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        http.close();
    }

    @Test
    void addsReplacesAndDeletesDocuments() throws Exception {
        // Given
        responses.addAll(List.of(new Response(202, "{\"taskUid\":1}"),
                new Response(200, "{\"status\":\"enqueued\"}"), new Response(200, "{\"status\":\"succeeded\"}"),
                new Response(202, "{\"taskUid\":2}"), new Response(200, "{\"status\":\"succeeded\"}"),
                new Response(202, "{\"taskUid\":3}"), new Response(200, "{\"status\":\"succeeded\"}")));

        // When
        index.upsert(new SearchIndex.Document("a", "Created"));
        index.upsert(new SearchIndex.Document("a", "Replaced"));
        index.delete("a");

        // Then
        assertThat(requests).extracting(Request::method)
                .containsExactly("POST", "GET", "GET", "POST", "GET", "DELETE", "GET");
        assertThat(requests).extracting(Request::target).containsExactly(
                "/meili/indexes/articles/documents?primaryKey=id", "/meili/tasks/1", "/meili/tasks/1",
                "/meili/indexes/articles/documents?primaryKey=id", "/meili/tasks/2",
                "/meili/indexes/articles/documents/a", "/meili/tasks/3");
        assertThat(requests).extracting(Request::authorization).containsOnly("Bearer test-key");
        assertThat(requests.stream().filter(request -> request.method().equals("POST")).map(Request::body))
                .containsExactly(json.readTree("[{\"id\":\"a\",\"text\":\"Created\"}]"),
                        json.readTree("[{\"id\":\"a\",\"text\":\"Replaced\"}]"));
    }

    @Test
    void usesNumberedPagesAndReturnsOnlyIdsInRankOrder() throws Exception {
        // Given
        responses.add(new Response(200, "{\"hits\":[{\"id\":\"b\"},{\"id\":\"a\"}],\"totalPages\":3}"));

        // When
        var page = index.search("café", 2, 2);

        // Then
        assertThat(page).isEqualTo(new SearchIndex.Page(List.of("b", "a"), 2, 2, true));
        assertThat(requests).containsExactly(new Request("POST", "/meili/indexes/articles/search", "Bearer test-key",
                json.readTree("{\"q\":\"café\",\"page\":2,\"hitsPerPage\":2,\"attributesToRetrieve\":[\"id\"]}")));
    }

    @Test
    void reportsAnAcceptedTaskThatFailsAsAnIndexingFailure() {
        // Given
        responses.addAll(List.of(new Response(202, "{\"taskUid\":7}"),
                new Response(200, "{\"status\":\"failed\"}")));

        // When / Then
        assertThatThrownBy(() -> index.upsert(new SearchIndex.Document("a", "Article")))
                .isInstanceOf(IOException.class).hasMessage("Meilisearch task 7 did not succeed.");
    }
}
