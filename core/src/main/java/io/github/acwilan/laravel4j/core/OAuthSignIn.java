package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Map;
import java.util.Objects;

/**
 * Runs OAuth authorization-code flows with PKCE for PostgreSQL session accounts.
 * The application configures provider credentials, maps routes, and protects the
 * account-linking POST with CSRF middleware. PostgreSQL holds pending attempts and
 * provider account bindings. {@link SessionAuth} owns the local authenticated session.
 */
public final class OAuthSignIn {
    private final DataSource database;
    private final SessionAuth auth;
    private final Map<String, Provider> providers;

    /**
     * Configures OAuth sign-in and account linking.
     * @param database application-managed data source containing the OAuth schema
     * @param auth local session authentication using the same account database
     * @param providers provider adapters keyed by the names used in entry and callback routes
     */
    public OAuthSignIn(DataSource database, SessionAuth auth, Map<String, Provider> providers) {
        this.database = Objects.requireNonNull(database);
        this.auth = Objects.requireNonNull(auth);
        this.providers = Map.copyOf(providers);
    }

    /** Provides authorization and identity operations for an OAuth service. */
    public interface Provider {
        /**
         * Builds the authorization URL with state and an S256 PKCE challenge.
         * @param state opaque state to be returned by the provider
         * @param verifier secret used to derive the PKCE challenge
         * @return provider authorization URL
         * @throws Exception if the URL cannot be built
         */
        String authorizationUrl(String state, String verifier) throws Exception;

        /**
         * Exchanges a code and resolves a stable provider identity.
         * @param code authorization code from the provider callback
         * @param verifier PKCE secret from the matching attempt
         * @return stable provider account ID, non-blank and at most 255 characters
         * @throws Exception if exchange or identity lookup fails
         */
        String subject(String code, String verifier) throws Exception;
    }

    /** The outcome of an OAuth callback. */
    public enum Result {
        /** The callback authenticated an account. */
        SIGNED_IN,
        /** The callback linked an external identity to the current account. */
        LINKED
    }

    /**
     * Starts provider sign-in for a guest. A successful callback requires an existing
     * provider binding to a local account.
     * @param request current HTTP request
     * @param provider configured provider name
     * @return a non-cacheable redirect to the provider's authorization endpoint
     * @throws HttpException for an unknown provider (404), an already-authenticated user (409),
     *         or a provider failure (502)
     * @throws SQLException if the session lookup or attempt storage fails
     */
    public Response beginSignIn(Request request, String provider) throws SQLException {
        if (auth.currentUser(request).isPresent()) {
            throw new HttpException(409, "Sign out before starting provider sign-in");
        }
        return begin(request, provider, null);
    }

    /**
     * Starts linking a provider identity to the currently authenticated account.
     * The calling route must enforce CSRF protection.
     * @param request authenticated POST request
     * @param provider configured provider name
     * @return a non-cacheable redirect to the provider's authorization endpoint
     * @throws HttpException for a guest (401), an unknown provider (404), a non-POST request (405),
     *         or a provider failure (502)
     * @throws SQLException if the session lookup or attempt storage fails
     */
    public Response beginLink(Request request, String provider) throws SQLException {
        if (!request.method().equals("POST")) {
            throw new HttpException(405, "Provider linking requires POST");
        }
        var user = auth.currentUser(request).orElseThrow(() -> new HttpException(401, "Sign in before linking"));
        return begin(request, provider, user.id());
    }

    /**
     * Completes the callback using an attempt bound to the same session, provider, and
     * local account state. Attempts expire after ten minutes. Starting another attempt for
     * the same session and provider replaces the previous one. A matching attempt is consumed
     * before handling a provider denial or exchanging the code, so it cannot be retried.
     * @param request callback request with the provider's state and authorization code
     * @param name configured provider name taken from the callback route
     * @return whether the callback signed in a local account or linked a provider account
     * @throws HttpException for an invalid, expired, or denied callback (400), an unlinked
     *         sign-in identity (403), an unknown provider (404), an occupied binding (409),
     *         or a provider failure or invalid provider identity (502)
     * @throws SQLException if account, session identity, or attempt database operations fail
     */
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
