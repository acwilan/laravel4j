package io.github.acwilan.laravel4j.inertia;

import io.github.acwilan.laravel4j.core.ApiTokens;
import io.github.acwilan.laravel4j.core.Application;
import io.github.acwilan.laravel4j.core.OAuthSignIn;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth;
import io.github.acwilan.laravel4j.core.SessionStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "SESSION_TEST_DB_URL", matches = ".+")
final class PostgresApiAuthTest {
    private final PGSimpleDataSource database = new PGSimpleDataSource();
    private final FakeProvider provider = new FakeProvider();

    PostgresApiAuthTest() {
        database.setURL(System.getenv("SESSION_TEST_DB_URL"));
        database.setUser(System.getenv("DB_USER"));
        database.setPassword(System.getenv("DB_PASSWORD"));
    }

    @BeforeEach
    void applySchema() throws Exception {
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            for (String name : new String[]{"session-auth.sql", "api-auth.sql"}) {
                try (var schema = SessionAuth.class.getResourceAsStream(name)) {
                    statement.execute(new String(schema.readAllBytes(), UTF_8)
                            .replace("CREATE TABLE ", "CREATE TABLE IF NOT EXISTS ")
                            .replace("CREATE INDEX ", "CREATE INDEX IF NOT EXISTS "));
                }
            }
        }
    }

    @Test
    void requiresBearerAuthenticationAndEveryScope() throws Exception {
        // Given
        var tokens = new ApiTokens(database);
        var owner = account();
        var read = tokens.issue(owner, Set.of("tasks:read"));
        var both = tokens.issue(owner, Set.of("tasks:read", "tasks:write"));
        try (var app = start(); var client = HttpClient.newHttpClient()) {
            // When
            var guest = send(client, app, "GET", "/api/read", null, null);
            var readOnly = send(client, app, "GET", "/api/read", null, read.secret());
            var denied = send(client, app, "GET", "/api/write", null, read.secret());
            var allowed = send(client, app, "GET", "/api/write", null, both.secret());

            // Then
            assertThat(guest.statusCode()).isEqualTo(401);
            assertThat(guest.headers().firstValue("WWW-Authenticate")).contains("Bearer");
            assertThat(readOnly.body()).isEqualTo(owner.email());
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(allowed.statusCode()).isEqualTo(204);
        }
    }

    @Test
    void revokesOnlyTheOwnersTokenAcrossInstances() throws Exception {
        // Given
        var tokens = new ApiTokens(database);
        var owner = account();
        var token = tokens.issue(owner, Set.of("tasks:read"));
        var otherToken = tokens.issue(owner, Set.of("tasks:read"));
        try (var app = start(); var client = HttpClient.newHttpClient()) {
            // When
            boolean foreignRevocation = tokens.revoke(account(), token.id());
            var before = send(client, app, "GET", "/api/read", null, token.secret());
            boolean revoked = tokens.revoke(owner, token.id());
            var after = send(client, app, "GET", "/api/read", null, token.secret());
            var unaffected = send(client, app, "GET", "/api/read", null, otherToken.secret());

            // Then
            assertThat(foreignRevocation).isFalse();
            assertThat(before.statusCode()).isEqualTo(200);
            assertThat(revoked).isTrue();
            assertThat(after.statusCode()).isEqualTo(401);
            assertThat(unaffected.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void rejectsCallbackStateFromAnotherBrowserOrProviderAndConsumesValidStateOnce() throws Exception {
        // Given
        try (var first = start(); var second = start(); var client = HttpClient.newHttpClient()) {
            var initial = send(client, first, "GET", "/oauth/start", null, null);
            String browser = cookie(initial);
            String callback = callback(initial);
            String otherBrowser = cookie(send(client, second, "GET", "/oauth/start", null, null));

            // When
            var wrongBrowser = send(client, second, "GET", callback, otherBrowser, null);
            var wrongProvider = send(client, second, "GET", callback.replace("/github?", "/other?"), browser, null);
            var wrongState = send(client, second, "GET", callback + "x", browser, null);
            var duplicate = send(client, second, "GET", callback + "&state=duplicate", browser, null);
            var valid = send(client, second, "GET", callback, browser, null);
            var replay = send(client, first, "GET", callback, browser, null);

            // Then
            assertThat(wrongBrowser.statusCode()).isEqualTo(400);
            assertThat(wrongProvider.statusCode()).isEqualTo(400);
            assertThat(wrongState.statusCode()).isEqualTo(400);
            assertThat(duplicate.statusCode()).isEqualTo(400);
            assertThat(valid.statusCode()).isEqualTo(403);
            assertThat(replay.statusCode()).isEqualTo(400);
            assertThat(provider.exchanges.get()).isOne();
        }
    }

    @Test
    void rejectsExpiredStateBeforeExchangingTheCode() throws Exception {
        // Given
        try (var app = start(); var client = HttpClient.newHttpClient()) {
            var initial = send(client, app, "GET", "/oauth/start", null, null);
            String browser = cookie(initial);
            try (var connection = database.getConnection();
                 var expire = connection.prepareStatement("""
                         UPDATE laravel4j_oauth_attempts SET expires_at = clock_timestamp() - interval '1 minute'
                         WHERE session_id = ?
                         """)) {
                expire.setString(1, browser.substring(browser.indexOf('=') + 1).split("[.]", 2)[0]);
                assertThat(expire.executeUpdate()).isOne();
            }

            // When
            var expired = send(client, app, "GET", callback(initial), browser, null);

            // Then
            assertThat(expired.statusCode()).isEqualTo(400);
            assertThat(provider.exchanges.get()).isZero();
        }
    }

    @Test
    void linksOnlyFromAnAuthenticatedSessionAndSignsInWithTheLinkedIdentity() throws Exception {
        // Given
        try (var app = start(); var client = HttpClient.newHttpClient()) {
            var guestLink = send(client, app, "POST", "/oauth/link", null, null);
            var registration = send(client, app, "POST", "/register", null, null);
            String owner = cookie(registration);

            // When
            var linkStart = send(client, app, "POST", "/oauth/link", owner, null);
            var linked = send(client, app, "GET", callback(linkStart), owner, null);
            var secondRegistration = send(client, app, "POST", "/register", null, null);
            String other = cookie(secondRegistration);
            var conflictStart = send(client, app, "POST", "/oauth/link", other, null);
            var conflict = send(client, app, "GET", callback(conflictStart), other, null);
            var signIn = send(client, app, "GET", "/oauth/start", null, null);
            var signedIn = send(client, app, "GET", callback(signIn), cookie(signIn), null);
            var profile = send(client, app, "GET", "/account", cookie(signedIn), null);
            var stale = send(client, app, "GET", "/account", cookie(signIn), null);

            // Then
            assertThat(guestLink.statusCode()).isEqualTo(401);
            assertThat(linked.body()).isEqualTo("LINKED");
            assertThat(conflict.statusCode()).isEqualTo(409);
            assertThat(signedIn.body()).isEqualTo("SIGNED_IN");
            assertThat(cookie(signedIn)).isNotEqualTo(cookie(signIn));
            assertThat(profile.body()).isEqualTo(registration.body());
            assertThat(stale.statusCode()).isEqualTo(401);
        }
    }

    private Application start() throws Exception {
        var auth = new SessionAuth(database);
        var tokens = new ApiTokens(database);
        var oauth = new OAuthSignIn(database, auth, Map.of("github", provider, "other", provider));
        var router = new Router();
        router.get("/oauth/start", request -> oauth.beginSignIn(request, "github"));
        router.post("/oauth/link", request -> oauth.beginLink(request, "github"));
        router.get("/oauth/callback/{provider}", request ->
                Response.text(200, oauth.complete(request, request.pathParam("provider")).name()));
        router.post("/register", request -> Response.text(200,
                auth.register(request, email(), "test password".toCharArray()).orElseThrow().email()));
        router.get("/account", request -> auth.currentUser(request)
                .map(user -> Response.text(200, user.email())).orElseGet(() -> Response.empty(401)));
        router.get("/api/read", tokens.requireScopes(Set.of("tasks:read"),
                (request, principal) -> Response.text(200, principal.user().email())));
        router.get("/api/write", tokens.requireScopes(Set.of("tasks:read", "tasks:write"),
                (request, principal) -> Response.empty(204)));
        return Application.start("127.0.0.1", 0, router, SessionStore.postgres(database));
    }

    private SessionAuth.User account() throws Exception {
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_users (email, password_hash) VALUES (?, 'unused') RETURNING id, email
                     """)) {
            insert.setString(1, email());
            try (var rows = insert.executeQuery()) {
                rows.next();
                return new SessionAuth.User(rows.getLong("id"), rows.getString("email"));
            }
        }
    }

    private static String email() {
        return UUID.randomUUID() + "@example.test";
    }

    private static HttpResponse<String> send(HttpClient client, Application app, String method, String path,
                                             String cookie, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String cookie(HttpResponse<?> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static String callback(HttpResponse<?> response) {
        String query = URI.create(response.headers().firstValue("Location").orElseThrow()).getRawQuery();
        return "/oauth/callback/github?code=fake&" + query;
    }

    private static final class FakeProvider implements OAuthSignIn.Provider {
        private final Map<String, String> verifiers = new ConcurrentHashMap<>();
        private final String subject = UUID.randomUUID().toString();
        private final AtomicInteger exchanges = new AtomicInteger();

        @Override
        public String authorizationUrl(String state, String verifier) {
            verifiers.put(verifier, state);
            return "https://provider.example.test/authorize?state=" + state;
        }

        @Override
        public String subject(String code, String verifier) {
            if (!code.equals("fake") || verifiers.remove(verifier) == null) {
                throw new IllegalArgumentException("Invalid test exchange");
            }
            exchanges.incrementAndGet();
            return subject;
        }
    }
}
