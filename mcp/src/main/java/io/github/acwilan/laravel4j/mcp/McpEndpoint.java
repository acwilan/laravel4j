package io.github.acwilan.laravel4j.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.HttpException;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Request;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

import static io.modelcontextprotocol.spec.McpSchema.ErrorCodes.*;

/**
 * Hosts MCP tools and resources over a stateless JSON-RPC endpoint on a Laravel4j {@link Router}.
 * The endpoint authenticates each POST and applies application policies to discovery, tool calls,
 * and resource reads. Configure registrations during application startup and mount them before
 * starting the HTTP server.
 *
 * {@snippet :
 * var endpoint = new McpEndpoint<>("notes", "1.0", auth::authenticate, policies);
 * endpoint.tool(findNote, FindNoteInput.class, Ability.READ, notebook, notes::find);
 * endpoint.resource(guide, Ability.READ, notebook, notes::readGuide);
 * endpoint.mount(router, "/mcp");
 * }
 *
 * @param <U> authenticated actor type
 * @param <A> application policy ability type
 */
public final class McpEndpoint<U, A> {
    private static final String ACTOR = "laravel4j.mcp.actor";

    private final String name;
    private final String version;
    private final Function<Request, Optional<U>> authenticate;
    private final Authorization<U, A> authorization;
    private final Map<String, Entry<U, A>> tools = new LinkedHashMap<>();
    private final Map<String, Entry<U, A>> resources = new LinkedHashMap<>();

    /**
     * Creates an endpoint with application-supplied authentication and policies.
     *
     * @param name server name advertised during initialization
     * @param version server version advertised during initialization
     * @param authenticate resolves a caller from each request, returning an empty optional
     *        if credentials are missing or invalid
     * @param authorization policies used for discovery and direct access
     * @throws NullPointerException if an argument is null
     */
    public McpEndpoint(String name, String version, Function<Request, Optional<U>> authenticate,
                       Authorization<U, A> authorization) {
        this.name = Objects.requireNonNull(name);
        this.version = Objects.requireNonNull(version);
        this.authenticate = Objects.requireNonNull(authenticate);
        this.authorization = Objects.requireNonNull(authorization);
    }

    /**
     * Registers a tool whose input schema is advertised to authorized callers and checked by the MCP SDK
     * before invocation. Arguments are decoded into the declared Java type. A schema violation or
     * decoding failure produces a tool error result without invoking the handler.
     *
     * @param <T> decoded argument type
     * @param tool MCP metadata including the required input schema
     * @param inputType Java type to decode the arguments into
     * @param ability permission required for discovery and invocation
     * @param policyResource subject supplied to the authorization policy
     * @param invoke handler receiving the authenticated actor and decoded arguments and returning the tool result
     * @return this endpoint for further registration
     * @throws IllegalArgumentException if the tool name is already registered
     * @throws NullPointerException if an argument, tool name, or input schema is null
     */
    public <T> McpEndpoint<U, A> tool(McpSchema.Tool tool, Class<T> inputType, A ability, Object policyResource,
                                    BiFunction<U, T, McpSchema.CallToolResult> invoke) {
        Objects.requireNonNull(tool.inputSchema(), "Tool input schema is required");
        Objects.requireNonNull(inputType);
        Objects.requireNonNull(invoke);
        register(tools, tool.name(), new Entry<>(ability, policyResource, (server, user) ->
                server.toolCall(tool, (context, request) -> {
                    T input;
                    try {
                        String arguments = Json.write(Objects.requireNonNullElse(request.arguments(), Map.of()));
                        input = Json.read(arguments.getBytes(StandardCharsets.UTF_8), inputType);
                    } catch (IllegalArgumentException | IOException exception) {
                        return McpSchema.CallToolResult.builder().isError(true)
                                .addTextContent("Arguments do not match the tool input type").build();
                    }
                    return invoke.apply(user.apply(context), input);
                })));
        return this;
    }

    /**
     * Registers a resource at a fixed absolute URI.
     *
     * @param resource MCP metadata including its absolute URI
     * @param ability permission required for discovery and reads
     * @param policyResource subject supplied to the authorization policy
     * @param read handler receiving the authenticated actor and returning the resource contents
     * @return this endpoint for further registration
     * @throws IllegalArgumentException if the resource URI is malformed, relative, or already registered
     * @throws NullPointerException if an argument or the resource URI is null
     */
    public McpEndpoint<U, A> resource(McpSchema.Resource resource, A ability, Object policyResource,
                                      Function<U, McpSchema.ReadResourceResult> read) {
        var uri = URI.create(resource.uri());
        if (!uri.isAbsolute()) {
            throw new IllegalArgumentException("Resource URI must be absolute");
        }
        Objects.requireNonNull(read);
        register(resources, resource.uri(), new Entry<>(ability, policyResource, (server, user) ->
                server.resources(new SyncResourceSpecification(resource,
                        (context, request) -> read.apply(user.apply(context))))));
        return this;
    }

    /**
     * Mounts a snapshot of the registered tools and resources on the given path.
     * POST handles requests and notifications. GET and DELETE return HTTP 405.
     * POSTs bearing an Origin header receive HTTP 403. An unauthenticated caller receives
     * HTTP 401 with a Bearer challenge. Accepted notifications receive HTTP 202.
     * Denied calls and reads use the same JSON-RPC errors as unavailable items.
     * Later registrations do not affect an already mounted route.
     *
     * @param router application router that will serve the endpoint
     * @param path route path for the MCP endpoint
     */
    public void mount(Router router, String path) {
        var transport = new RouteTransport();
        var toolEntries = Map.copyOf(tools);
        var resourceEntries = Map.copyOf(resources);
        var server = McpServer.sync(transport).serverInfo(name, version)
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).resources(false, false).build());
        tools.values().forEach(entry -> entry.registration().register(server, this::actor));
        resources.values().forEach(entry -> entry.registration().register(server, this::actor));
        server.build();
        router.post(path, request -> handle(request, transport, toolEntries, resourceEntries)
                .withHeader("Cache-Control", "no-store"));
        router.get(path, request -> methodNotAllowed());
        router.delete(path, request -> methodNotAllowed());
    }

    private Response handle(Request request, RouteTransport transport, Map<String, Entry<U, A>> toolEntries,
                            Map<String, Entry<U, A>> resourceEntries) throws IOException {
        if (request.header("Origin").isPresent()) {
            return Response.empty(403);
        }
        var user = authenticate.apply(request);
        if (user.isEmpty()) {
            return Response.empty(401).withHeader("WWW-Authenticate", "Bearer");
        }
        if (request.header("MCP-Protocol-Version").filter(version -> !transport.protocolVersions().contains(version))
                .isPresent()) {
            return invalidRequest();
        }

        McpSchema.JSONRPCMessage message;
        try {
            JsonNode body = request.json(JsonNode.class);
            if (!body.isObject() || !body.path("method").isTextual()) {
                return invalidRequest();
            }
            message = McpSchema.deserializeJsonRpcMessage(transport.mapper, body.toString());
        } catch (HttpException exception) {
            if (exception.status() != 400) {
                throw exception;
            }
            return error(400, null, PARSE_ERROR, "Malformed JSON");
        } catch (IllegalArgumentException | IOException exception) {
            return invalidRequest();
        }
        if (!McpSchema.JSONRPC_VERSION.equals(message.jsonrpc())) {
            return invalidRequest();
        }

        var context = McpTransportContext.create(Map.of(ACTOR, user.get()));
        if (message instanceof McpSchema.JSONRPCNotification notification) {
            transport.handler.handleNotification(context, notification).block();
            return Response.empty(202);
        }
        if (!(message instanceof McpSchema.JSONRPCRequest call)) {
            return invalidRequest();
        }
        try {
            if (call.method().equals(McpSchema.METHOD_TOOLS_CALL)
                    && !allowed(user, toolEntries.get(parameter(call, "name")))) {
                return error(200, call.id(), INVALID_PARAMS, "Tool unavailable");
            }
            if (call.method().equals(McpSchema.METHOD_RESOURCES_READ)
                    && !allowed(user, resourceEntries.get(parameter(call, "uri")))) {
                return error(200, call.id(), RESOURCE_NOT_FOUND, "Resource unavailable");
            }
            var result = transport.handler.handleRequest(context, call).block();
            if (result.error() != null && result.error().code() == INTERNAL_ERROR) {
                return error(200, call.id(), INTERNAL_ERROR, "Internal error");
            }
            if (result.result() instanceof McpSchema.ListToolsResult listed) {
                var visible = listed.tools().stream().filter(tool -> allowed(user, toolEntries.get(tool.name())))
                        .toList();
                result = McpSchema.JSONRPCResponse.result(call.id(), McpSchema.ListToolsResult.builder(visible).build());
            }
            if (result.result() instanceof McpSchema.ListResourcesResult listed) {
                var visible = listed.resources().stream()
                        .filter(resource -> allowed(user, resourceEntries.get(resource.uri()))).toList();
                result = McpSchema.JSONRPCResponse.result(call.id(),
                        McpSchema.ListResourcesResult.builder(visible).build());
            }
            return Response.bytes(200, "application/json",
                    transport.mapper.writeValueAsString(result).getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException exception) {
            System.getLogger(McpEndpoint.class.getName()).log(System.Logger.Level.ERROR, "MCP request failed", exception);
            return error(200, call.id(), INTERNAL_ERROR, "Internal error");
        }
    }

    private boolean allowed(Optional<U> user, Entry<U, A> entry) {
        return entry != null && authorization.allows(user, entry.ability(), entry.resource());
    }

    @SuppressWarnings("unchecked")
    private U actor(McpTransportContext context) {
        return (U) context.get(ACTOR);
    }

    private static String parameter(McpSchema.JSONRPCRequest call, String key) {
        if (call.params() instanceof Map<?, ?> params && params.get(key) instanceof String value) {
            return value;
        }
        return "";
    }

    private static Response methodNotAllowed() {
        return Response.empty(405).withHeader("Allow", "POST");
    }

    private static Response invalidRequest() {
        return error(400, null, INVALID_REQUEST, "Invalid MCP request");
    }

    private static Response error(int status, Object id, int code, String message) {
        return Response.json(status, new ErrorResponse(McpSchema.JSONRPC_VERSION, id, new RpcError(code, message)));
    }

    private static <U, A> void register(Map<String, Entry<U, A>> entries, String key, Entry<U, A> entry) {
        if (entries.putIfAbsent(Objects.requireNonNull(key), entry) != null) {
            throw new IllegalArgumentException("Duplicate MCP registration: " + key);
        }
    }

    /** A registered MCP item with its policy ability and subject. */
    private record Entry<U, A>(A ability, Object resource, Registration<U> registration) {
        private Entry {
            Objects.requireNonNull(ability);
            Objects.requireNonNull(resource);
        }
    }

    /** Installs an MCP item for an authorized caller. */
    private interface Registration<U> {
        void register(McpServer.StatelessSyncSpecification server, Function<McpTransportContext, U> actor);
    }

    /** The JSON-RPC response envelope for a transport error. */
    private record ErrorResponse(String jsonrpc, Object id, RpcError error) {}

    /** An error code and message returned by JSON-RPC. */
    private record RpcError(int code, String message) {}

    /** Adapts the framework router to the stateless MCP transport. */
    private static final class RouteTransport implements McpStatelessServerTransport {
        private final McpJsonMapper mapper = McpJsonDefaults.getMapper();
        private McpStatelessServerHandler handler;

        @Override
        public void setMcpHandler(McpStatelessServerHandler handler) {
            this.handler = handler;
        }

        @Override
        public Mono<Void> closeGracefully() {
            return Mono.empty();
        }
    }
}
