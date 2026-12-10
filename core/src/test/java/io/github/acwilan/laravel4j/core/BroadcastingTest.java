package io.github.acwilan.laravel4j.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Broadcasting.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class BroadcastingTest {
    private static final String ORIGIN = "https://app.example.test";

    @ParameterizedTest
    @CsvSource({"PUBLIC, false", "PRIVATE, true", "PRESENCE, true"})
    void subscribersReceiveApplicationEventsOnlyFromTheirChannel(Kind kind, boolean signedIn) throws Exception {
        // Given
        var events = new EventBus();
        try (var app = start(events); var http = HttpClient.newHttpClient()) {
            var inbox = new Inbox();
            var channel = new Broadcasting.Channel(kind, "tasks");
            WebSocket socket = connect(app, http, kind, signedIn ? cookie(app, http, "1") : null, ORIGIN, inbox);
            assertThat(inbox.next().path("type").asText()).isEqualTo("subscribed");
            if (kind == Kind.PRESENCE) {
                assertThat(inbox.next().path("type").asText()).isEqualTo("presence");
            }
            events.dispatch(new TaskUpdated(new Broadcasting.Channel(kind, "other"), 4));
            Kind otherKind = kind == Kind.PUBLIC ? Kind.PRIVATE : Kind.PUBLIC;
            events.dispatch(new TaskUpdated(new Broadcasting.Channel(otherKind, "tasks"), 5));

            // When
            events.dispatch(new TaskUpdated(channel, 6));

            // Then
            JsonNode message = inbox.next();
            assertThat(message.path("type").asText()).isEqualTo("event");
            assertThat(message.path("event").asText()).isEqualTo("task.updated");
            assertThat(message.path("data").path("id").asInt()).isEqualTo(6);
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "PRIVATE, , https://app.example.test",
            "PRIVATE, 2, https://app.example.test",
            "PRIVATE, 1, https://other.example.test",
            "PRESENCE, , https://app.example.test",
            "PRESENCE, 2, https://app.example.test"
    })
    void rejectsUnauthorizedUpgrades(Kind kind, String user, String origin) throws Exception {
        // Given
        try (var app = start(new EventBus()); var http = HttpClient.newHttpClient()) {
            String cookie = user == null ? null : cookie(app, http, user);

            // When
            Throwable failure = catchThrowable(() -> connect(app, http, kind, cookie, origin, new Inbox()));

            // Then
            assertThat(failure).hasCauseInstanceOf(WebSocketHandshakeException.class);
            var handshake = (WebSocketHandshakeException) failure.getCause();
            assertThat(handshake.getResponse().statusCode()).isEqualTo(403);
        }
    }

    @Test
    void presenceTracksMembersAcrossMultipleConnections() throws Exception {
        // Given
        try (var app = start(new EventBus()); var http = HttpClient.newHttpClient()) {
            String firstUser = cookie(app, http, "1");
            var firstInbox = new Inbox();
            WebSocket first = connect(app, http, Kind.PRESENCE, firstUser, ORIGIN, firstInbox);
            assertThat(firstInbox.next().path("type").asText()).isEqualTo("subscribed");
            assertThat(firstInbox.next().path("members").size()).isEqualTo(1);
            var secondInbox = new Inbox();
            WebSocket second = connect(app, http, Kind.PRESENCE, cookie(app, http, "3"), ORIGIN, secondInbox);
            assertThat(secondInbox.next().path("type").asText()).isEqualTo("subscribed");
            assertThat(secondInbox.next().path("members").size()).isEqualTo(2);
            assertThat(firstInbox.next().path("members").get(1).path("data").path("name").asText()).isEqualTo("User 3");

            // When
            WebSocket anotherTab = connect(app, http, Kind.PRESENCE, firstUser, ORIGIN, new Inbox());
            int membersAfterJoin = secondInbox.next().path("members").size();
            first.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
            int membersAfterFirstClose = secondInbox.next().path("members").size();
            anotherTab.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
            JsonNode remaining = secondInbox.next().path("members");

            // Then
            assertThat(membersAfterJoin).isEqualTo(2);
            assertThat(membersAfterFirstClose).isEqualTo(2);
            assertThat(remaining.size()).isEqualTo(1);
            assertThat(remaining.get(0).path("id").asText()).isEqualTo("3");
            second.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
        }
    }

    private static Application start(EventBus events) throws Exception {
        var authorization = new Authorization<String, String>();
        authorization.register(Broadcasting.Channel.class, (user, ability, channel) ->
                ability.equals("subscribe") && channel.name().equals("tasks") && !user.equals("2"));
        var broadcasting = new Broadcasting<>(Set.of(ORIGIN),
                request -> request.existingSession().flatMap(session -> session.get("user", String.class)),
                authorization, "subscribe", user -> new Broadcasting.Member(user, Map.of("name", "User " + user)));
        broadcasting.listen(events, TaskUpdated.class, "task.updated", TaskUpdated::channel,
                event -> Map.of("id", event.id()));

        var router = new Router();
        router.broadcasting(broadcasting);
        router.post("/test-sign-in/{user}", request -> {
            request.session().put("user", request.pathParam("user"));
            return Response.empty(204);
        });
        return Application.start("127.0.0.1", 0, router);
    }

    private static String cookie(Application app, HttpClient http, String user) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + app.port() + "/test-sign-in/" + user))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        var response = http.send(request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(204);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static WebSocket connect(Application app, HttpClient http, Kind kind, String cookie, String origin,
                                     Inbox inbox) throws Exception {
        var builder = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).header("Origin", origin);
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        return builder.buildAsync(URI.create("ws://127.0.0.1:" + app.port() + "/broadcasting?kind="
                        + kind.name() + "&channel=tasks"), inbox)
                .get(5, TimeUnit.SECONDS);
    }

    private record TaskUpdated(Broadcasting.Channel channel, int id) {
    }

    private static final class Inbox implements WebSocket.Listener {
        private final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final StringBuilder pending = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            pending.append(data);
            if (last) {
                messages.add(pending.toString());
                pending.setLength(0);
            }
            socket.request(1);
            return null;
        }

        JsonNode next() throws Exception {
            String message = messages.poll(5, TimeUnit.SECONDS);
            assertThat(message).as("WebSocket message").isNotNull();
            return Json.read(message.getBytes(UTF_8), JsonNode.class);
        }
    }
}
