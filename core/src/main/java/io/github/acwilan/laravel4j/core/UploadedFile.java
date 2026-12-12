package io.github.acwilan.laravel4j.core;

import java.util.Optional;

/** A bounded, in-memory upload. The filename and media type are supplied by the client. */
public final class UploadedFile {
    private final String filename;
    private final String contentType;
    private final byte[] bytes;

    UploadedFile(String filename, String contentType, byte[] bytes) {
        this.filename = filename;
        this.contentType = contentType;
        this.bytes = bytes;
    }

    /** Returns the client-supplied filename. */
    public String filename() {
        return filename;
    }

    /** Returns the uploaded part’s content type. */
    public Optional<String> contentType() {
        return Optional.ofNullable(contentType);
    }

    /** Returns the upload length in bytes. */
    public int size() {
        return bytes.length;
    }

    /** Returns the uploaded content as bytes. */
    public byte[] bytes() {
        return bytes.clone();
    }
}
