package io.github.acwilan.laravel4j.core;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/**
 * Creates salted PBKDF2-HMAC-SHA256 password hashes suitable for a single text column.
 * The caller owns and should clear the input character arrays when finished.
 */
public final class PasswordHasher {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 600_000;
    private static final String PREFIX = "pbkdf2-sha256$" + ITERATIONS + "$";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;

    private PasswordHasher() {}

    /**
     * Derives a password hash with a fresh random salt and 600,000 iterations.
     * @param password password to hash
     * @return an encoded string containing the algorithm, iteration count, salt, and derived hash
     * @throws IllegalStateException if password hashing is unavailable
     */
    public static String hash(char[] password) {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] hash = derive(password, salt);
        return PREFIX + Base64.getEncoder().encodeToString(salt) + "$" + Base64.getEncoder().encodeToString(hash);
    }

    /**
     * Checks a password using the stored salt and compares the derived bytes to the stored hash.
     * @param password candidate password
     * @param storedHash encoded hash previously produced by {@link #hash(char[])}
     * @return whether the password matches. A null, malformed, or unsupported hash yields {@code false}
     * @throws IllegalStateException if password hashing is unavailable
     */
    public static boolean verify(char[] password, String storedHash) {
        if (storedHash == null || !storedHash.startsWith(PREFIX)) {
            return false;
        }
        String[] parts = storedHash.substring(PREFIX.length()).split("\\$", -1);
        if (parts.length != 2) {
            return false;
        }
        byte[] salt;
        byte[] expected;
        try {
            salt = Base64.getDecoder().decode(parts[0]);
            expected = Base64.getDecoder().decode(parts[1]);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
        if (salt.length != SALT_BYTES || expected.length != HASH_BYTES) {
            return false;
        }
        byte[] actual = derive(password, salt);
        try {
            return MessageDigest.isEqual(expected, actual);
        } finally {
            Arrays.fill(actual, (byte) 0);
        }
    }

    private static byte[] derive(char[] password, byte[] salt) {
        var spec = new PBEKeySpec(Objects.requireNonNull(password), salt, ITERATIONS, HASH_BYTES * Byte.SIZE);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Password hashing unavailable", failure);
        } finally {
            spec.clearPassword();
        }
    }
}
