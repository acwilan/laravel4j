package io.github.acwilan.laravel4j.storage;

import java.io.IOException;
import java.io.InputStream;

/**
 * A storage disk addressed by relative, slash-separated keys. Each segment starts
 * with an ASCII letter, digit, underscore, or hyphen. Remaining characters may also
 * include periods, and the last character cannot be a period. A key has at most
 * 1,024 characters and each segment has at most 255.
 *
 * <p>Choose keys in application code when storing uploads. For tests that exercise
 * real file operations without an S3 service, inject a {@link LocalStorage} rooted
 * in a fresh temporary directory.
 */
public interface FileStorage {
    /**
     * Creates or replaces a file from bytes already held in memory.
     *
     * @param key relative storage key
     * @param contents bytes to write
     * @param contentType media type to record when supported, or {@code null}
     * @throws IllegalArgumentException if the key is invalid
     * @throws IOException if writing the file fails
     */
    void put(String key, byte[] contents, String contentType) throws IOException;

    /**
     * Opens a file for streaming. The caller closes the stream.
     *
     * @param key relative storage key
     * @return stream of the stored bytes
     * @throws IllegalArgumentException if the key is invalid
     * @throws java.nio.file.NoSuchFileException if the file is missing
     * @throws IOException if opening the file fails
     */
    InputStream open(String key) throws IOException;

    /**
     * Deletes a file. A missing file is already deleted.
     *
     * @param key relative storage key
     * @throws IllegalArgumentException if the key is invalid
     * @throws IOException if deletion fails
     */
    void delete(String key) throws IOException;
}
