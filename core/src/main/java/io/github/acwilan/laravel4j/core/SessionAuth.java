package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Authenticates local accounts using passwords and server-side HTTP sessions.
 * PostgreSQL holds account records and password hashes. The session holds the account ID
 * and session version. The application owns credential collection and any additional
 * registration, email verification, or access policy.
 *
 * @see AccountLinks
 * @see OAuthSignIn
 */
public final class SessionAuth {
    private static final String SESSION_VERSION = "laravel4j.auth.version";
    private static final String USER_ID = "laravel4j.auth.userId";

    private final DataSource database;
    private final String dummyHash = PasswordHasher.hash(new char[0]);

    /**
     * Uses the supplied data source for local accounts.
     * @param database application-managed data source containing the session authentication schema
     */
    public SessionAuth(DataSource database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * Identifies a local account without exposing its credentials.
     * @param id database account ID
     * @param email account email address
     */
    public record User(long id, String email) {}

    /**
     * Creates a local account and signs it in, renewing the session ID on success.
     * @param request current HTTP request
     * @param email address to strip and lowercase before storing
     * @param password password to hash, with the input array owned by the caller
     * @return the signed-in account, or empty if the normalized email already exists
     * @throws IllegalArgumentException if the normalized email or password is empty
     * @throws SQLException if the account cannot be inserted
     */
    public Optional<User> register(Request request, String email, char[] password) throws SQLException {
        String normalized = normalize(email);
        if (normalized.isEmpty() || password.length == 0) {
            throw new IllegalArgumentException("Email and password are required");
        }
        String hash = PasswordHasher.hash(password);
        User user;
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_users (email, password_hash) VALUES (?, ?)
                     ON CONFLICT (email) DO NOTHING RETURNING id
                     """)) {
            insert.setString(1, normalized);
            insert.setString(2, hash);
            try (var rows = insert.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                user = new User(rows.getLong("id"), normalized);
            }
        }
        authenticate(request, user, 0);
        return Optional.of(user);
    }

    /**
     * Checks the supplied password and renews the session ID on success.
     * @param request current HTTP request
     * @param email address to strip and lowercase before lookup
     * @param password candidate password, with the input array owned by the caller
     * @return the signed-in account, or empty if the account or password does not match
     * @throws SQLException if the account lookup fails
     */
    public Optional<User> signIn(Request request, String email, char[] password) throws SQLException {
        String normalized = normalize(email);
        User user = null;
        String hash = dummyHash;
        long version = 0;
        try (var connection = database.getConnection();
             var select = connection.prepareStatement(
                     "SELECT id, password_hash, session_version FROM laravel4j_users WHERE email = ?")) {
            select.setString(1, normalized);
            try (var rows = select.executeQuery()) {
                if (rows.next()) {
                    user = new User(rows.getLong("id"), normalized);
                    hash = rows.getString("password_hash");
                    version = rows.getLong("session_version");
                }
            }
        }
        if (!PasswordHasher.verify(password, hash) || user == null) {
            return Optional.empty();
        }
        authenticate(request, user, version);
        return Optional.of(user);
    }

    /**
     * Invalidates the entire current session, including application attributes, if one exists.
     * @param request current HTTP request
     */
    public void signOut(Request request) {
        request.existingSession().ifPresent(Session::invalidate);
    }

    /**
     * Resolves the account from an existing session without creating a session.
     * A deleted account or changed session version causes the existing session to be invalidated.
     * @param request current HTTP request
     * @return the account if the session contains a current identity, or empty otherwise
     * @throws SQLException if the account lookup fails
     */
    public Optional<User> currentUser(Request request) throws SQLException {
        var session = request.existingSession();
        Optional<Long> id = session.flatMap(value -> value.get(USER_ID, Long.class));
        if (id.isEmpty()) {
            return Optional.empty();
        }
        try (var connection = database.getConnection();
             var select = connection.prepareStatement("SELECT email FROM laravel4j_users WHERE id = ? AND session_version = ?")) {
            select.setLong(1, id.get());
            select.setLong(2, session.flatMap(value -> value.get(SESSION_VERSION, Long.class)).orElse(0L));
            try (var rows = select.executeQuery()) {
                if (rows.next()) {
                    return Optional.of(new User(id.get(), rows.getString("email")));
                }
                session.orElseThrow().invalidate();
                return Optional.empty();
            }
        }
    }

    /**
     * Runs the next handler only when {@link #currentUser(Request)} resolves an account.
     * @param guest application handler that determines the response for unauthenticated requests
     * @return middleware that checks for an authenticated session
     */
    public Middleware requireUser(Handler guest) {
        Objects.requireNonNull(guest);
        return (request, next) -> currentUser(request).isPresent() ? next.handle(request) : guest.handle(request);
    }

    static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    static void authenticate(Request request, User user, long version) {
        request.renewSessionId();
        request.session().put(USER_ID, user.id());
        request.session().put(SESSION_VERSION, version);
    }
}
