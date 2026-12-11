package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** First-party bearer credentials backed by PostgreSQL. */
public final class ApiTokens {
    private static final Pattern SCOPE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9:_.-]{0,127}");
    private final DataSource database;

    /** Configures bearer tokens backed by the supplied data source. */
    public ApiTokens(DataSource database) {
        this.database = Objects.requireNonNull(database);
    }

    /** A newly issued bearer token and its metadata. */
    public record Issued(UUID id, String secret) {
        /** Returns token metadata without exposing the bearer secret. */
        @Override
        public String toString() {
            return "Issued[id=" + id + "]";
        }
    }

    /** The identity and scopes associated with an authenticated bearer token. */
    public record Principal(SessionAuth.User user, Set<String> scopes) {
        /** Creates a principal with an immutable set of scopes. */
        public Principal {
            scopes = Set.copyOf(scopes);
        }
    }

    /** Handles a request authenticated by a scoped bearer token. */
    @FunctionalInterface
    public interface ScopedHandler {
        /** Handles the request as the authenticated principal. */
        Response handle(Request request, Principal principal) throws Exception;
    }

    /** Returns the plaintext once. The caller authorizes the account and requested scopes. */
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

    /** Revokes an issued token. */
    public boolean revoke(SessionAuth.User user, UUID id) throws SQLException {
        try (var connection = database.getConnection();
             var delete = connection.prepareStatement("DELETE FROM laravel4j_api_tokens WHERE id = ? AND user_id = ?")) {
            delete.setObject(1, id);
            delete.setLong(2, user.id());
            return delete.executeUpdate() == 1;
        }
    }

    /** Authenticates a bearer token with the required scopes. */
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

    /** Requires a bearer token with every specified scope before invoking the handler. */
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
