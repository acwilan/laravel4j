package io.github.acwilan.laravel4j.core;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/**
 * Issues and redeems purpose-bound tokens for PostgreSQL session accounts.
 * Only token digests are stored. The application owns authorization to issue links,
 * delivery of the plaintext token, and responses to link requests. Issuing another
 * token for the same account and purpose replaces the previous token.
 */
public final class AccountLinks {
    private final DataSource database;

    /**
     * Uses the supplied data source to manage account links.
     * @param database application-managed data source containing the session authentication schema
     */
    public AccountLinks(DataSource database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * Issues a password-reset token valid for 30 minutes.
     * @param email account email to normalize before lookup
     * @return the plaintext token for delivery, or empty if the account is absent
     * @throws SQLException if the token cannot be stored
     */
    public Optional<String> issuePasswordReset(String email) throws SQLException {
        return issue(email, "reset", 30);
    }

    /**
     * Issues an email-verification token valid for 60 minutes.
     * @param user account whose email address is used for lookup
     * @return the plaintext token for delivery, or empty if the account is missing or already verified
     * @throws SQLException if the token cannot be stored
     */
    public Optional<String> issueEmailVerification(SessionAuth.User user) throws SQLException {
        return issue(user.email(), "verify", 60);
    }

    /**
     * Checks verification status by account ID.
     * @param user account to check
     * @return whether the account exists and has a verification timestamp
     * @throws SQLException if the verification status cannot be read
     */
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

    /**
     * Consumes a matching, unexpired reset token. A successful update advances the account's
     * session version so existing authenticated sessions are rejected on their next lookup.
     * @param token plaintext password-reset token
     * @param password replacement password, with the input array owned by the caller
     * @return whether the password changed. Invalid, expired, replaced, or already redeemed tokens,
     *         empty passwords, and tokens issued for an earlier session version yield {@code false}
     * @throws SQLException if redemption fails in the database
     */
    public boolean resetPassword(String token, char[] password) throws SQLException {
        byte[] digest = OpaqueSecrets.digestToken(token);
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

    /**
     * Consumes a matching, unexpired verification token and marks the account verified.
     * @param token plaintext email-verification token
     * @return whether the account became verified. Invalid, expired, replaced, or already redeemed
     *         tokens and accounts already verified yield {@code false}
     * @throws SQLException if redemption fails in the database
     */
    public boolean verifyEmail(String token) throws SQLException {
        byte[] digest = OpaqueSecrets.digestToken(token);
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

    private Optional<String> issue(String email, String purpose, int minutes) throws SQLException {
        String token = OpaqueSecrets.generate();
        try (var connection = database.getConnection();
             var insert = connection.prepareStatement("""
                     INSERT INTO laravel4j_account_links (digest, user_id, purpose, session_version, expires_at)
                     SELECT ?, id, ?, session_version, CURRENT_TIMESTAMP + (? * interval '1 minute')
                     FROM laravel4j_users WHERE email = ? AND (? = 'reset' OR email_verified_at IS NULL)
                     ON CONFLICT (user_id, purpose) DO UPDATE SET digest = EXCLUDED.digest,
                         session_version = EXCLUDED.session_version, expires_at = EXCLUDED.expires_at
                     """)) {
            insert.setBytes(1, OpaqueSecrets.digestToken(token));
            insert.setString(2, purpose);
            insert.setInt(3, minutes);
            insert.setString(4, SessionAuth.normalize(email));
            insert.setString(5, purpose);
            return insert.executeUpdate() == 1
                    ? Optional.of(token)
                    : Optional.empty();
        }
    }
}
