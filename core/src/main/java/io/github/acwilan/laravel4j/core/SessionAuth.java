package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** PostgreSQL accounts authenticated through the HTTP session. */
public final class SessionAuth {
    private static final String SESSION_VERSION = "laravel4j.auth.version";
    private static final String USER_ID = "laravel4j.auth.userId";

    private final DataSource database;
    private final String dummyHash = PasswordHasher.hash(new char[0]);

    /** Configures authentication with the supplied data source and password hasher. */
    public SessionAuth(DataSource database) {
        this.database = Objects.requireNonNull(database);
    }

    /** The account identity stored in the session. */
    public record User(long id, String email) {}

    /** Registers and signs in a user. An empty result indicates a duplicate email. */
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

    /** Signs in a user. An empty result indicates invalid credentials. */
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

    /** Removes the authenticated identity from the session. */
    public void signOut(Request request) {
        request.existingSession().ifPresent(Session::invalidate);
    }

    /** Looks up the authenticated session user. */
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

    /** Returns the authenticated user or rejects the request. */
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
