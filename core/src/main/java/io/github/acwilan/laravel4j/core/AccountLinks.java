package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;

/** Issues and redeems purpose-bound links for PostgreSQL session accounts. */
public final class AccountLinks {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DataSource database;

    public AccountLinks(DataSource database) {
        this.database = Objects.requireNonNull(database);
    }

    public Optional<String> issuePasswordReset(String email) throws SQLException {
        return issue(email, "reset", 30);
    }

    public Optional<String> issueEmailVerification(SessionAuth.User user) throws SQLException {
        return issue(user.email(), "verify", 60);
    }

    public boolean emailVerified(SessionAuth.User user) throws SQLException {
        try (var connection = database.getConnection();
             var select = connection.prepareStatement("""
                     SELECT 1 FROM laravel4j_users WHERE id = ? AND email_verified_at IS NOT NULL
                     """)) {
            select.setLong(1, user.id());
            try (var rows = select.executeQuery()) {
                return rows.next();
            }
        }
    }

    private Optional<String> issue(String email, String purpose, int minutes) throws SQLException {
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_account_links (digest, user_id, purpose, session_version, expires_at)
                     SELECT ?, id, ?, session_version, CURRENT_TIMESTAMP + (? * interval '1 minute')
                     FROM laravel4j_users WHERE email = ? AND (? = 'reset' OR email_verified_at IS NULL)
                     ON CONFLICT (user_id, purpose) DO UPDATE SET digest = EXCLUDED.digest,
                         session_version = EXCLUDED.session_version, expires_at = EXCLUDED.expires_at
                     """)) {
            insert.setBytes(1, digest(secret));
            insert.setString(2, purpose);
            insert.setInt(3, minutes);
            insert.setString(4, SessionAuth.normalize(email));
            insert.setString(5, purpose);
            return insert.executeUpdate() == 1
                    ? Optional.of(Base64.getUrlEncoder().withoutPadding().encodeToString(secret))
                    : Optional.empty();
        }
    }

    public boolean resetPassword(String token, char[] password) throws SQLException {
        byte[] digest = parse(token);
        if (digest == null || password.length == 0) {
            return false;
        }
        try (var connection = database.getConnection();
             var update = connection.prepareStatement("""
                     WITH redeemed AS (
                         DELETE FROM laravel4j_account_links
                         WHERE digest = ? AND purpose = 'reset' AND expires_at > clock_timestamp()
                         RETURNING user_id, session_version
                     )
                     UPDATE laravel4j_users AS users SET password_hash = ?, session_version = users.session_version + 1
                     FROM redeemed WHERE users.id = redeemed.user_id AND users.session_version = redeemed.session_version
                     """)) {
            update.setBytes(1, digest);
            update.setString(2, PasswordHasher.hash(password));
            return update.executeUpdate() == 1;
        }
    }

    public boolean verifyEmail(String token) throws SQLException {
        byte[] digest = parse(token);
        if (digest == null) {
            return false;
        }
        try (var connection = database.getConnection();
             var update = connection.prepareStatement("""
                     WITH redeemed AS (
                         DELETE FROM laravel4j_account_links
                         WHERE digest = ? AND purpose = 'verify' AND expires_at > clock_timestamp()
                         RETURNING user_id
                     )
                     UPDATE laravel4j_users AS users SET email_verified_at = clock_timestamp()
                     FROM redeemed WHERE users.id = redeemed.user_id AND users.email_verified_at IS NULL
                     """)) {
            update.setBytes(1, digest);
            return update.executeUpdate() == 1;
        }
    }

    private static byte[] parse(String token) {
        if (token == null || token.length() != 43) {
            return null;
        }
        try {
            byte[] secret = Base64.getUrlDecoder().decode(token);
            return token.equals(Base64.getUrlEncoder().withoutPadding().encodeToString(secret))
                    ? digest(secret) : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static byte[] digest(byte[] secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
