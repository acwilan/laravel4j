package io.github.acwilan.laravel4j.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Generates URL-safe random credentials and computes SHA-256 digests of the decoded bytes.
 * Only canonical token strings are accepted for digesting. The database can store the digest while the caller delivers the credential.
 */
final class OpaqueSecrets {
    private static final SecureRandom RANDOM = new SecureRandom();

    private OpaqueSecrets() {}

    static String generate() {
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    }

    static byte[] digestToken(String token) {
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
