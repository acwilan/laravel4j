package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Map;
import java.util.Objects;

/** OAuth authorization-code flows for PostgreSQL session accounts. */
public final class OAuthSignIn {
    private final DataSource database;
    private final SessionAuth auth;
    private final Map<String, Provider> providers;

    /** Configures OAuth sign-in and account linking. */
    public OAuthSignIn(DataSource database, SessionAuth auth, Map<String, Provider> providers) {
        this.database = Objects.requireNonNull(database);
        this.auth = Objects.requireNonNull(auth);
        this.providers = Map.copyOf(providers);
    }

    /** Provides authorization and identity operations for an OAuth service. */
    public interface Provider {
        /** Builds an authorization URL with state and the S256 challenge for verifier. */
        String authorizationUrl(String state, String verifier) throws Exception;

        /** Exchanges the code with its PKCE verifier and returns the provider's stable account ID. */
        String subject(String code, String verifier) throws Exception;
    }

    /** The outcome of an OAuth callback. */
    public enum Result {
        /** The callback authenticated an account. */
        SIGNED_IN,
        /** The callback linked an external identity to the current account. */
        LINKED
    }

    /** Starts OAuth sign-in and returns the provider authorization URL. */
    public Response beginSignIn(Request request, String provider) throws SQLException {
        if (auth.currentUser(request).isPresent()) {
            throw new HttpException(409, "Sign out before starting provider sign-in");
        }
        return begin(request, provider, null);
    }

    /** Starts linking an OAuth identity to the current account. */
    public Response beginLink(Request request, String provider) throws SQLException {
        if (!request.method().equals("POST")) {
            throw new HttpException(405, "Provider linking requires POST");
        }
        var user = auth.currentUser(request).orElseThrow(() -> new HttpException(401, "Sign in before linking"));
        return begin(request, provider, user.id());
    }

    /** Consumes a pending attempt on the provider-specific callback route. */
    public Result complete(Request request, String name) throws SQLException {
        Provider provider = provider(name);
        byte[] digest = OpaqueSecrets.digestToken(parameter(request, "state"));
        if (digest == null) {
            throw invalidCallback();
        }
        Long userId = auth.currentUser(request).map(SessionAuth.User::id).orElse(null);
        var session = request.existingSession().orElseThrow(OAuthSignIn::invalidCallback);
        String verifier = consume(session.id(), name, digest, userId);
        String code = parameter(request, "code");
        if (code == null || request.query().containsKey("error")) {
            throw invalidCallback();
        }
        String subject;
        try {
            subject = provider.subject(code, verifier);
        } catch (Exception failure) {
            throw providerFailure(failure);
        }
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new HttpException(502, "Invalid provider account");
        }
        if (userId == null) {
            signIn(request, name, subject);
            return Result.SIGNED_IN;
        }
        if (auth.currentUser(request).map(SessionAuth.User::id).filter(userId::equals).isEmpty()) {
            throw invalidCallback();
        }
        link(name, subject, userId);
        return Result.LINKED;
    }

    private Response begin(Request request, String name, Long userId) throws SQLException {
        Provider provider = provider(name);
        String state = OpaqueSecrets.generate();
        String verifier = OpaqueSecrets.generate();
        String location;
        try {
            location = provider.authorizationUrl(state, verifier);
        } catch (Exception failure) {
            throw providerFailure(failure);
        }
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_oauth_attempts (session_id, provider, digest, verifier, user_id, expires_at)
                     VALUES (?, ?, ?, ?, ?, clock_timestamp() + interval '10 minutes')
                     ON CONFLICT (session_id, provider) DO UPDATE SET digest = EXCLUDED.digest,
                         verifier = EXCLUDED.verifier, user_id = EXCLUDED.user_id, expires_at = EXCLUDED.expires_at
                     """)) {
            insert.setString(1, request.session().id());
            insert.setString(2, name);
            insert.setBytes(3, OpaqueSecrets.digestToken(state));
            insert.setString(4, verifier);
            insert.setObject(5, userId, Types.BIGINT);
            insert.executeUpdate();
        }
        return Response.redirect(location).withHeader("Cache-Control", "no-store");
    }

    private String consume(String sessionId, String provider, byte[] digest, Long userId) throws SQLException {
        try (var connection = database.getConnection();
             var delete = connection.prepareStatement("""
                     DELETE FROM laravel4j_oauth_attempts
                     WHERE session_id = ? AND provider = ? AND digest = ?
                         AND user_id IS NOT DISTINCT FROM ? AND expires_at > clock_timestamp()
                     RETURNING verifier
                     """)) {
            delete.setString(1, sessionId);
            delete.setString(2, provider);
            delete.setBytes(3, digest);
            delete.setObject(4, userId, Types.BIGINT);
            try (var rows = delete.executeQuery()) {
                if (!rows.next()) {
                    throw invalidCallback();
                }
                return rows.getString("verifier");
            }
        }
    }

    private void signIn(Request request, String provider, String subject) throws SQLException {
        try (var connection = database.getConnection();
             var select = connection.prepareStatement("""
                     SELECT users.id, users.email, users.session_version FROM laravel4j_oauth_identities AS identities
                     JOIN laravel4j_users AS users ON users.id = identities.user_id
                     WHERE identities.provider = ? AND identities.subject = ?
                     """)) {
            select.setString(1, provider);
            select.setString(2, subject);
            try (var rows = select.executeQuery()) {
                if (!rows.next()) {
                    throw new HttpException(403, "Sign in locally and link this provider account first");
                }
                var user = new SessionAuth.User(rows.getLong("id"), rows.getString("email"));
                SessionAuth.authenticate(request, user, rows.getLong("session_version"));
            }
        }
    }

    private void link(String provider, String subject, long userId) throws SQLException {
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_oauth_identities (provider, subject, user_id) VALUES (?, ?, ?)
                     ON CONFLICT DO NOTHING
                     """)) {
            insert.setString(1, provider);
            insert.setString(2, subject);
            insert.setLong(3, userId);
            if (insert.executeUpdate() == 0) {
                throw new HttpException(409, "Provider account is already linked or this provider slot is occupied");
            }
        }
    }

    private Provider provider(String name) {
        Provider provider = providers.get(name);
        if (provider == null) {
            throw new HttpException(404, "Unknown OAuth provider");
        }
        return provider;
    }

    private static String parameter(Request request, String name) {
        var values = request.query().get(name);
        return values != null && values.size() == 1 && !values.getFirst().isBlank() ? values.getFirst() : null;
    }

    private static HttpException invalidCallback() {
        return new HttpException(400, "Invalid or expired OAuth callback");
    }

    private static HttpException providerFailure(Exception failure) {
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return new HttpException(502, "OAuth provider request failed");
    }
}
