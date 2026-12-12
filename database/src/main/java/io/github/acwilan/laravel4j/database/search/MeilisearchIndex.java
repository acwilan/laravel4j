package io.github.acwilan.laravel4j.database.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** HTTP adapter for a Meilisearch index with the primary key `id`. */
public final class MeilisearchIndex implements SearchIndex {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http;
    private final String endpoint;
    private final String indexPath;
    private final String apiKey;
    private final Duration timeout;

    /** Configures an HTTP client and connection for a Meilisearch index. */
    public MeilisearchIndex(HttpClient http, URI endpoint, String index, String apiKey, Duration timeout) {
        this.http = Objects.requireNonNull(http);
        if (endpoint.getHost() == null || endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null
                || endpoint.getRawFragment() != null
                || !("http".equalsIgnoreCase(endpoint.getScheme()) || "https".equalsIgnoreCase(endpoint.getScheme()))) {
            throw new IllegalArgumentException("Meilisearch requires an HTTP(S) base URL.");
        }
        this.endpoint = endpoint.toString().replaceFirst("/+$", "");
        SearchIndex.validateId(index);
        indexPath = "/indexes/" + index;
        this.apiKey = Objects.requireNonNull(apiKey);
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Meilisearch timeout must be positive.");
        }
        this.timeout = timeout;
    }

    /** {@inheritDoc} */
    @Override
    public void upsert(Document document) throws IOException, InterruptedException {
        mutate("POST", indexPath + "/documents?primaryKey=id", List.of(document));
    }

    /** {@inheritDoc} */
    @Override
    public void delete(String id) throws IOException, InterruptedException {
        SearchIndex.validateId(id);
        mutate("DELETE", indexPath + "/documents/" + id, null);
    }

    /** {@inheritDoc} */
    @Override
    public Page search(String query, int page, int size) throws IOException, InterruptedException {
        SearchIndex.validatePage(query, page, size);
        var result = request("POST", indexPath + "/search", Map.of("q", query.isBlank() ? "" : query,
                "page", page, "hitsPerPage", size, "attributesToRetrieve", List.of("id")), timeout);
        var hits = result.path("hits");
        var totalPages = result.path("totalPages");
        if (!hits.isArray() || !totalPages.isIntegralNumber() || !totalPages.canConvertToInt()) {
            throw new IOException("Invalid Meilisearch search response.");
        }
        var ids = new ArrayList<String>();
        for (var hit : hits) {
            var id = hit.path("id");
            if (!id.isTextual()) {
                throw new IOException("Invalid Meilisearch hit ID.");
            }
            ids.add(id.textValue());
        }
        return new Page(ids, page, size, page < totalPages.intValue());
    }

    private void mutate(String method, String path, Object body) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        var taskId = request(method, path, body, timeout).path("taskUid");
        if (!taskId.isIntegralNumber() || !taskId.canConvertToLong() || taskId.longValue() < 0) {
            throw new IOException("Missing Meilisearch task ID.");
        }
        String taskPath = "/tasks/" + taskId.longValue();
        long remaining;
        while ((remaining = deadline - System.nanoTime()) > 0) {
            var task = request("GET", taskPath, null, Duration.ofNanos(remaining));
            switch (task.path("status").asText()) {
                case "succeeded" -> { return; }
                case "enqueued", "processing" ->
                        Thread.sleep(Duration.ofNanos(Math.min(remaining, Duration.ofMillis(50).toNanos())));
                default -> throw new IOException("Meilisearch task " + taskId.longValue() + " did not succeed.");
            }
        }
        throw new HttpTimeoutException("Timed out waiting for Meilisearch task " + taskId.longValue() + ".");
    }

    private JsonNode request(String method, String path, Object body, Duration requestTimeout)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(endpoint + path)).timeout(requestTimeout);
        if (!apiKey.isEmpty()) {
            request.header("Authorization", "Bearer " + apiKey);
        }
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
        }
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Meilisearch returned HTTP " + response.statusCode() + ".");
        }
        var result = JSON.readTree(response.body());
        if (result == null || !result.isObject()) {
            throw new IOException("Invalid Meilisearch response.");
        }
        return result;
    }
}
