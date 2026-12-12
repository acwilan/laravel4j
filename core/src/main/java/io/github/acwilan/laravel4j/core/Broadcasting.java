package io.github.acwilan.laravel4j.core;

import com.fasterxml.jackson.databind.JsonNode;
import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.websocket.server.JettyServerUpgradeRequest;
import org.eclipse.jetty.ee11.websocket.server.JettyServerUpgradeResponse;
import org.eclipse.jetty.ee11.websocket.server.config.JettyWebSocketServletContainerInitializer;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Bridges application events to a single application's WebSocket subscribers. */
public final class Broadcasting<U, A> {
    private static final Pattern CHANNEL_NAME = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}");

    /** Specifies the access model for a channel. */
    public enum Kind {
        /** A channel available without a membership check. */
        PUBLIC,
        /** An authorized channel with no membership roster. */
        PRIVATE,
        /** An authorized channel with a membership roster. */
        PRESENCE
    }

    /** A channel name and its access rules. */
    public record Channel(Kind kind, String name) {
        /** Creates and validates a channel definition. */
        public Channel {
            Objects.requireNonNull(kind);
            if (!CHANNEL_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("Invalid broadcast channel name");
            }
        }
    }

    /** Public profile projected from the authenticated user. IDs must be stable across connections. */
    public record Member(String id, Map<String, ?> data) {
        /** Creates the broadcaster with the supplied channel configuration. */
        public Member {
            if (id.isBlank()) {
                throw new IllegalArgumentException("Presence member ID must not be blank");
            }
            data = Map.copyOf(data);
        }
    }

    /** Resolves the user associated with an incoming connection. */
    @FunctionalInterface
    public interface CurrentUser<U> {
        /** Returns the current user for the request. */
        Optional<U> resolve(Request request) throws Exception;
    }

    private final Set<String> origins;
    private final CurrentUser<U> currentUser;
    private final Authorization<U, A> authorization;
    private final A subscribeAbility;
    private final Function<? super U, Member> members;
    private final Map<Channel, Set<Subscriber>> subscribers = new HashMap<>();

    /** Configures the exact browser origins and the policy ability checked for protected channels. */
    public Broadcasting(Set<String> origins, CurrentUser<U> currentUser, Authorization<U, A> authorization,
                        A subscribeAbility, Function<? super U, Member> members) {
        this.origins = Set.copyOf(origins);
        if (this.origins.isEmpty() || this.origins.contains("null") || this.origins.contains("*")) {
            throw new IllegalArgumentException("Configure explicit WebSocket origins");
        }
        this.currentUser = Objects.requireNonNull(currentUser);
        this.authorization = Objects.requireNonNull(authorization);
        this.subscribeAbility = Objects.requireNonNull(subscribeAbility);
        this.members = Objects.requireNonNull(members);
    }

    /** Projects a named broadcast and its payload from an existing application event. */
    public <E> void listen(EventBus events, Class<E> type, String name,
                           Function<? super E, Channel> channel, Function<? super E, ?> payload) {
        Objects.requireNonNull(name);
        Objects.requireNonNull(channel);
        Objects.requireNonNull(payload);
        events.listen(type, event -> publish(channel.apply(event), name, payload.apply(event)));
    }

    void configure(ServletContextHandler context) {
        JettyWebSocketServletContainerInitializer.configure(context, (servletContext, sockets) -> {
            sockets.setMaxOutgoingFrames(32);
            sockets.addMapping("/broadcasting", this::upgrade);
        });
    }

    private Object upgrade(JettyServerUpgradeRequest upgrade, JettyServerUpgradeResponse response) throws Exception {
        List<String> origin = upgrade.getHeaders("Origin");
        if (origin.size() != 1 || !origins.contains(origin.getFirst())) {
            response.sendForbidden("Origin is not allowed");
            return null;
        }

        var request = new Request(upgrade.getHttpServletRequest(), Map.of());
        Channel channel;
        try {
            channel = new Channel(Kind.valueOf(queryValue(request, "kind").toUpperCase(Locale.ROOT)),
                    queryValue(request, "channel"));
        } catch (IllegalArgumentException exception) {
            response.sendError(400, "Invalid broadcast channel");
            return null;
        } catch (HttpException exception) {
            response.sendError(exception.status(), exception.getMessage());
            return null;
        }

        return ExecutionContext.empty().call(() -> authorize(request, response, channel));
    }

    private Subscriber authorize(Request request, JettyServerUpgradeResponse response, Channel channel) throws Exception {
        if (channel.kind() == Kind.PUBLIC) {
            return new Subscriber(channel, null, null);
        }
        Optional<U> user = currentUser.resolve(request);
        if (!authorization.allows(user, subscribeAbility, channel)) {
            response.sendForbidden("Subscription is not allowed");
            return null;
        }
        if (channel.kind() == Kind.PRIVATE) {
            return new Subscriber(channel, null, null);
        }
        Member member = Objects.requireNonNull(members.apply(user.orElseThrow()));
        JsonNode profile = Json.tree(member);
        return new Subscriber(channel, member.id(), profile);
    }

    private static String queryValue(Request request, String key) {
        List<String> values = request.query().getOrDefault(key, List.of());
        if (values.size() != 1) {
            throw new IllegalArgumentException("Expected one " + key);
        }
        return values.getFirst();
    }

    private synchronized void publish(Channel channel, String name, Object payload) {
        var listeners = subscribers.get(Objects.requireNonNull(channel));
        if (listeners != null) {
            send(listeners, Json.write(new BroadcastMessage("event", name, payload)));
        }
    }

    private synchronized void join(Subscriber subscriber) {
        var listeners = subscribers.computeIfAbsent(subscriber.channel, ignored -> new LinkedHashSet<>());
        listeners.add(subscriber);
        subscriber.send("{\"type\":\"subscribed\"}");
        if (subscriber.memberId != null) {
            sendRoster(listeners);
        }
    }

    private synchronized void leave(Subscriber subscriber) {
        var listeners = subscribers.get(subscriber.channel);
        if (listeners == null || !listeners.remove(subscriber)) {
            return;
        }
        if (listeners.isEmpty()) {
            subscribers.remove(subscriber.channel);
        } else if (subscriber.memberId != null) {
            sendRoster(listeners);
        }
    }

    private void sendRoster(Set<Subscriber> listeners) {
        var roster = new LinkedHashMap<String, JsonNode>();
        for (var subscriber : listeners) {
            roster.putIfAbsent(subscriber.memberId, subscriber.profile);
        }
        send(listeners, Json.write(Map.of("type", "presence", "members", roster.values())));
    }

    private void send(Set<Subscriber> listeners, String message) {
        for (var subscriber : List.copyOf(listeners)) {
            subscriber.send(message);
        }
    }

    /** A message sent over a broadcast connection. */
    private record BroadcastMessage(String type, String event, Object data) {
    }

    /** WebSocket endpoint instance created by Broadcasting for an authorized connection. */
    public final class Subscriber implements Session.Listener.AutoDemanding {
        private final Channel channel;
        private final String memberId;
        private final JsonNode profile;
        private Session socket;

        private Subscriber(Channel channel, String memberId, JsonNode profile) {
            this.channel = channel;
            this.memberId = memberId;
            this.profile = profile;
        }

        /** {@inheritDoc} */
        @Override
        public void onWebSocketOpen(Session session) {
            socket = session;
            join(this);
        }

        /** {@inheritDoc} */
        @Override
        public void onWebSocketText(String message) {
            socket.close(StatusCode.POLICY_VIOLATION, "Receive-only endpoint", Callback.NOOP);
        }

        /** {@inheritDoc} */
        @Override
        public void onWebSocketBinary(ByteBuffer message, Callback callback) {
            callback.succeed();
            socket.close(StatusCode.POLICY_VIOLATION, "Receive-only endpoint", Callback.NOOP);
        }

        /** {@inheritDoc} */
        @Override
        public void onWebSocketClose(int statusCode, String reason, Callback callback) {
            try {
                leave(this);
            } finally {
                callback.succeed();
            }
        }

        private void send(String message) {
            socket.sendText(message, Callback.from(() -> {}, failure -> socket.disconnect()));
        }
    }
}
