package io.github.acwilan.laravel4j.storage;

import java.io.IOException;
import java.io.InputStream;

/** A storage disk addressed by relative, slash-separated keys. */
public interface FileStorage {
    /** Creates or replaces a file. The media type may be null. */
    void put(String key, byte[] contents, String contentType) throws IOException;

    /** Opens a file or throws NoSuchFileException. The caller closes the stream. */
    InputStream open(String key) throws IOException;

    /** Deletes a file. A missing file is already deleted. */
    void delete(String key) throws IOException;
}
