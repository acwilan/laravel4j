package io.github.acwilan.laravel4j.core;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * Encrypts strings with AES-256-GCM. The application supplies and protects the keys.
 * New payloads use the active key. Reads can also use previous keys retained during rotation.
 */
public final class Encrypter {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String PREFIX = "v1.";
    private final List<SecretKey> keys;

    private Encrypter(List<SecretKey> keys) {
        this.keys = List.copyOf(keys);
    }

    /**
     * Loads the active key from {@code APP_KEY} and optional previous keys from the
     * comma-separated {@code APP_PREVIOUS_KEYS}. Each key is a Base64-encoded 32-byte value.
     * @param environment application key configuration
     * @return an encrypter using the configured keys
     * @throws IllegalArgumentException if the active key is missing or any configured key is invalid
     */
    public static Encrypter from(Environment environment) {
        var keys = new ArrayList<SecretKey>();
        keys.add(environment.required("APP_KEY", Encrypter::parseKey));
        keys.addAll(environment.getOrDefault("APP_PREVIOUS_KEYS", "", value -> {
            if (value.isEmpty()) {
                return List.<SecretKey>of();
            }
            return Arrays.stream(value.split(",", -1)).map(String::strip).map(Encrypter::parseKey).toList();
        }));
        return new Encrypter(keys);
    }

    /**
     * Encrypts UTF-8 text using the active key and a fresh random nonce.
     * @param plaintext text to encrypt
     * @return a versioned, URL-safe payload containing the nonce and authenticated ciphertext
     * @throws IllegalStateException if encryption is unavailable
     */
    public String encrypt(String plaintext) {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, keys.getFirst(), nonce);
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] payload = ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Encryption unavailable", failure);
        }
    }

    /**
     * Authenticates and decrypts a payload, trying the active key before any previous keys.
     * @param ciphertext encoded payload from {@link #encrypt(String)}
     * @return recovered text
     * @throws IllegalArgumentException if the payload is malformed, unsupported, or fails
     *         authentication with every configured key
     * @throws IllegalStateException if decryption is unavailable
     */
    public String decrypt(String ciphertext) {
        if (ciphertext == null || !ciphertext.startsWith(PREFIX)) {
            throw invalidCiphertext();
        }
        String encoded = ciphertext.substring(PREFIX.length());
        byte[] payload;
        try {
            payload = Base64.getUrlDecoder().decode(encoded);
        } catch (IllegalArgumentException malformed) {
            throw invalidCiphertext();
        }
        if (payload.length < NONCE_BYTES + TAG_BITS / Byte.SIZE
                || !Base64.getUrlEncoder().withoutPadding().encodeToString(payload).equals(encoded)) {
            throw invalidCiphertext();
        }
        byte[] nonce = Arrays.copyOf(payload, NONCE_BYTES);
        for (SecretKey key : keys) {
            try {
                Cipher cipher = cipher(Cipher.DECRYPT_MODE, key, nonce);
                byte[] plaintext = cipher.doFinal(payload, NONCE_BYTES, payload.length - NONCE_BYTES);
                return new String(plaintext, StandardCharsets.UTF_8);
            } catch (AEADBadTagException mismatch) {
                // A previous key may authenticate this value.
            } catch (GeneralSecurityException failure) {
                throw new IllegalStateException("Decryption unavailable", failure);
            }
        }
        throw invalidCiphertext();
    }

    private static Cipher cipher(int mode, SecretKey key, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        return cipher;
    }

    private static SecretKey parseKey(String value) {
        byte[] bytes = Base64.getDecoder().decode(value);
        try {
            if (bytes.length != 32) {
                throw new IllegalArgumentException("Expected a 256-bit AES key");
            }
            return new SecretKeySpec(bytes, "AES");
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private static IllegalArgumentException invalidCiphertext() {
        return new IllegalArgumentException("Invalid ciphertext");
    }
}
