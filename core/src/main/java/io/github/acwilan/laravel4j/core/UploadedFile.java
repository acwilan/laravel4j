package io.github.acwilan.laravel4j.core;

import java.util.Optional;

/**
 * An in-memory upload parsed from a multipart request. The filename and media
 * type are client-supplied metadata. The framework retains the original
 * content bytes and exposes copies. Obtain uploads from {@link Request#files()}.
 * Choose a storage key in application code and validate the content before
 * relying on its reported media type.
 */
public final class UploadedFile {
    private final String filename;
    private final String contentType;
    private final byte[] bytes;

    UploadedFile(String filename, String contentType, byte[] bytes) {
        this.filename = filename;
        this.contentType = contentType;
        this.bytes = bytes;
    }

    /**
     * Returns the client-supplied filename.
     *
     * @return the client-supplied filename
     */
    public String filename() {
        return filename;
    }

    /**
     * Returns the supplied content type, or an empty optional when absent.
     *
     * @return the supplied content type, or an empty optional when absent
     */
    public Optional<String> contentType() {
        return Optional.ofNullable(contentType);
    }

    /**
     * Returns the size in bytes.
     *
     * @return the size in bytes
     */
    public int size() {
        return bytes.length;
    }

    /**
     * Returns a defensive copy of the uploaded bytes.
     *
     * @return a defensive copy of the uploaded bytes
     */
    public byte[] bytes() {
        return bytes.clone();
    }
}
