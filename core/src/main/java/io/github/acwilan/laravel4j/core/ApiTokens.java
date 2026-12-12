package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Manages first-party bearer credentials with explicit scopes.
 * PostgreSQL stores the credential digest and scopes. Tokens have no automatic expiry and
 * remain usable until revoked or their account is removed. The application decides who may
 * issue tokens and which scopes they may receive, then delivers the plaintext securely.
 */
public final class ApiTokens {
    private static final Pattern SCOPE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9:_.-]{0,127}");
    private final DataSource database;

    /**
     * Uses the supplied data source to manage tokens.
     * @param database application-managed data source containing the API authentication schema
     */
    public ApiTokens(DataSource database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * A new bearer credential. Treat {@link #secret()} like a password.
     * @param id token ID used for revocation
     * @param secret plaintext bearer credential available through the issuance result
     */
    public record Issued(UUID id, String secret) {
        /**
         * Formats the token ID for display without exposing the bearer credential.
         * @return string representation containing the token ID
         */
        @Override
        public String toString() {
            return "Issued[id=" + id + "]";
        }
    }

    /**
     * The identity and exact scopes associated with a bearer token.
     * @param user authenticated account
     * @param scopes granted scope names, copied into an immutable set
     */
    public record Principal(SessionAuth.User user, Set<String> scopes) {
        /**
         * Creates a principal by taking an immutable copy of the granted scopes.
         * @param user authenticated account
         * @param scopes granted scope names
         */
        public Principal {
            scopes = Set.copyOf(scopes);
        }
    }

    /** Handles a request authenticated by a scoped bearer token. */
    @FunctionalInterface
    public interface ScopedHandler {
        /**
         * Handles the request as the authenticated principal.
         * @param request current HTTP request
         * @param principal account and scopes authenticated by the bearer token
         * @return HTTP response
         * @throws Exception if request handling fails
         */
        Response handle(Request request, Principal principal) throws Exception;
    }

    /**
     * Issues a token and returns the plaintext credential once.
     * @param user account that owns the token
     * @param scopes non-empty set of scope names. Each begins with an ASCII letter or digit
     *        and can contain up to 128 ASCII letters, digits, colons, underscores, dots, or hyphens
     * @return the new token ID and plaintext credential
     * @throws IllegalArgumentException if the scopes are empty or contain an invalid name
     * @throws SQLException if the token cannot be stored
     */
    public Issued issue(SessionAuth.User user, Set<String> scopes) throws SQLException {
        scopes = checkedScopes(scopes);
        UUID id = UUID.randomUUID();
        String secret = OpaqueSecrets.generate();
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_api_tokens (id, user_id, digest, scopes) VALUES (?, ?, ?, ?)
                     """)) {
            insert.setObject(1, id);
            insert.setLong(2, user.id());
            insert.setBytes(3, OpaqueSecrets.digestToken(secret));
            var array = connection.createArrayOf("text", scopes.toArray(String[]::new));
            try {
                insert.setArray(4, array);
                insert.executeUpdate();
            } finally {
                array.free();
            }
        }
        return new Issued(id, secret);
    }

    /**
     * Deletes the token if it belongs to the supplied account.
     * @param user token owner
     * @param id token ID from {@link Issued#id()}
     * @return whether a token was deleted
     * @throws SQLException if deletion fails
     */
    public boolean revoke(SessionAuth.User user, UUID id) throws SQLException {
        try (var connection = database.getConnection();
             var delete = connection.prepareStatement("DELETE FROM laravel4j_api_tokens WHERE id = ? AND user_id = ?")) {
            delete.setObject(1, id);
            delete.setLong(2, user.id());
            return delete.executeUpdate() == 1;
        }
    }

    /**
     * Looks up a bearer credential from the {@code Authorization} header.
     * Scope checks are performed separately by {@link #requireScopes(Set, ScopedHandler)}.
     * @param request current HTTP request
     * @return the token principal, or empty if the credential is absent, malformed, or unknown
     * @throws SQLException if the token lookup fails
     */
    public Optional<Principal> authenticate(Request request) throws SQLException {
        String header = request.header("Authorization").orElse("");
        byte[] digest = header.regionMatches(true, 0, "Bearer ", 0, 7)
                ? OpaqueSecrets.digestToken(header.substring(7).strip()) : null;
        if (digest == null) {
            return Optional.empty();
        }
        try (var connection = database.getConnection();
             var select = connection.prepareStatement("""
                     SELECT users.id, users.email, tokens.scopes FROM laravel4j_api_tokens AS tokens
                     JOIN laravel4j_users AS users ON users.id = tokens.user_id WHERE tokens.digest = ?
                     """)) {
            select.setBytes(1, digest);
            try (var rows = select.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                var array = rows.getArray("scopes");
                try {
                    var user = new SessionAuth.User(rows.getLong("id"), rows.getString("email"));
                    return Optional.of(new Principal(user, Set.of((String[]) array.getArray())));
                } finally {
                    array.free();
                }
            }
        }
    }

    /**
     * Requires a bearer credential with every specified scope, matched exactly.
     * An invalid or missing credential produces HTTP 401 with a bearer challenge. A valid
     * credential missing a required scope produces HTTP 403 with {@code insufficient_scope}.
     * @param scopes non-empty set of valid scope names as defined by {@link #issue(SessionAuth.User, Set)}
     * @param handler handler invoked with the authenticated principal on success
     * @return a handler that authenticates and checks scopes before dispatch
     * @throws IllegalArgumentException if the scopes are empty or contain an invalid name
     */
    public Handler requireScopes(Set<String> scopes, ScopedHandler handler) {
        Set<String> required = checkedScopes(scopes);
        Objects.requireNonNull(handler);
        return request -> {
            var principal = authenticate(request);
            if (principal.isEmpty()) {
                return Response.empty(401).withHeader("WWW-Authenticate", "Bearer");
            }
            if (!principal.get().scopes().containsAll(required)) {
                return Response.empty(403).withHeader("WWW-Authenticate", "Bearer error=\"insufficient_scope\"");
            }
            return handler.handle(request, principal.get());
        };
    }

    private static Set<String> checkedScopes(Set<String> scopes) {
        Set<String> copy = Set.copyOf(scopes);
        if (copy.isEmpty() || copy.stream().anyMatch(scope -> !SCOPE.matcher(scope).matches())) {
            throw new IllegalArgumentException("At least one valid scope is required");
        }
        return copy;
    }
}
