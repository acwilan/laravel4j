package io.github.acwilan.laravel4j.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Router;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

final class McpEndpointTest {
    private static final String RESOURCE_URI = "app://notes/guide";
    private final HttpClient client = HttpClient.newHttpClient();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger reads = new AtomicInteger();
    private Application app;

    record Input(int count) {}
    record Note(String owner) {}
    enum Ability { CALL, READ }

    @AfterEach
    void close() throws Exception {
        if (app != null) {
            app.close();
        }
        client.close();
    }

    @Test
    void endpointIsAbsentUntilMounted() throws Exception {
        // Given
        app = Application.start("127.0.0.1", 0, new Router());

        // When
        var response = post("ping", Map.of(), null);

        // Then
        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    void initializesAStatelessMcpConnection() throws Exception {
        // Given
        start();

        // When
        var result = rpc("initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "test", "version", "1")), "owner").path("result");

        // Then
        assertThat(result.path("protocolVersion").asText()).isEqualTo("2025-11-25");
        assertThat(result.path("capabilities").has("tools")).isTrue();
        assertThat(result.path("capabilities").has("resources")).isTrue();
    }

    @Test
    void discoversTheAuthorizedToolAndItsSchema() throws Exception {
        // Given
        start();

        // When
        var tools = rpc("tools/list", Map.of(), "owner").path("result").path("tools");

        // Then
        assertThat(tools).hasSize(1);
        assertThat(tools.get(0).path("name").asText()).isEqualTo("count");
        assertThat(tools.get(0).at("/inputSchema/properties/count/type").asText()).isEqualTo("integer");
    }

    @Test
    void discoversTheAuthorizedResource() throws Exception {
        // Given
        start();

        // When
        var resources = rpc("resources/list", Map.of(), "owner").path("result").path("resources");

        // Then
        assertThat(resources).hasSize(1);
        assertThat(resources.get(0).path("uri").asText()).isEqualTo(RESOURCE_URI);
    }

    @Test
    void invokesAnAuthorizedToolWithTypedInputAndTheAuthenticatedActor() throws Exception {
        // Given
        start();

        // When
        var result = rpc("tools/call", Map.of("name", "count", "arguments", Map.of("count", 3)), "owner");

        // Then
        assertThat(result.at("/result/content/0/text").asText()).isEqualTo("owner:3");
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsSchemaViolationsBeforeInvokingTheTool() throws Exception {
        // Given
        start();

        // When
        var result = rpc("tools/call", Map.of("name", "count", "arguments", Map.of("count", 0)), "owner");

        // Then
        assertThat(result.at("/result/isError").asBoolean()).isTrue();
        assertThat(calls).hasValue(0);
    }

    @Test
    void readsAnAuthorizedResourceAsTheAuthenticatedActor() throws Exception {
        // Given
        start();

        // When
        var result = rpc("resources/read", Map.of("uri", RESOURCE_URI), "owner");

        // Then
        assertThat(result.at("/result/contents/0/text").asText()).isEqualTo("Guide for owner");
        assertThat(reads).hasValue(1);
    }

    @Test
    void requiresAuthenticationBeforeDiscovery() throws Exception {
        // Given
        start();

        // When
        var response = post("tools/list", Map.of(), null);

        // Then
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
    }

    @Test
    void hidesToolsWhenThePolicyDeniesAccess() throws Exception {
        // Given
        start();

        // When
        var result = rpc("tools/list", Map.of(), "guest");

        // Then
        assertThat(result.at("/result/tools")).isEmpty();
    }

    @Test
    void hidesResourcesWhenThePolicyDeniesAccess() throws Exception {
        // Given
        start();

        // When
        var result = rpc("resources/list", Map.of(), "guest");

        // Then
        assertThat(result.at("/result/resources")).isEmpty();
    }

    @Test
    void rejectsDirectCallsToAnUnauthorizedTool() throws Exception {
        // Given
        start();

        // When
        var result = rpc("tools/call", Map.of("name", "count", "arguments", Map.of("count", 3)), "guest");

        // Then
        assertThat(result.at("/error/code").asInt()).isEqualTo(McpSchema.ErrorCodes.INVALID_PARAMS);
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsDirectReadsOfAnUnauthorizedResource() throws Exception {
        // Given
        start();

        // When
        var result = rpc("resources/read", Map.of("uri", RESOURCE_URI), "guest");

        // Then
        assertThat(result.at("/error/code").asInt()).isEqualTo(McpSchema.ErrorCodes.RESOURCE_NOT_FOUND);
        assertThat(reads).hasValue(0);
    }

    private void start() throws Exception {
        var policies = new Authorization<String, Ability>();
        policies.register(Note.class, (user, ability, note) -> user.equals(note.owner()));
        var router = new Router();
        var endpoint = new McpEndpoint<>("notes", "1.0", request -> request.header("Authorization")
                .filter(header -> header.equals("Bearer owner") || header.equals("Bearer guest"))
                .map(header -> header.substring("Bearer ".length())), policies);
        var note = new Note("owner");
        var tool = McpSchema.Tool.builder().name("count").inputSchema(McpJsonDefaults.getMapper(), """
                {"type":"object","properties":{"count":{"type":"integer","minimum":1}},
                 "required":["count"],"additionalProperties":false}
                """).build();
        endpoint.tool(tool, Input.class, Ability.CALL, note, (user, input) -> {
            calls.incrementAndGet();
            return McpSchema.CallToolResult.builder().addTextContent(user + ":" + input.count()).build();
        });
        var resource = McpSchema.Resource.builder(RESOURCE_URI, "Guide").mimeType("text/plain").build();
        endpoint.resource(resource, Ability.READ, note, user -> {
            reads.incrementAndGet();
            return McpSchema.ReadResourceResult.builder(List.of(
                    McpSchema.TextResourceContents.builder(RESOURCE_URI, "Guide for " + user)
                            .mimeType("text/plain").build())).build();
        });
        endpoint.mount(router, "/mcp");
        app = Application.start("127.0.0.1", 0, router);
    }

    private JsonNode rpc(String method, Map<String, ?> params, String token) throws Exception {
        var response = post(method, params, token);
        assertThat(response.statusCode()).isEqualTo(200);
        return Json.read(response.body(), JsonNode.class);
    }

    private HttpResponse<byte[]> post(String method, Map<String, ?> params, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(
                        Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
