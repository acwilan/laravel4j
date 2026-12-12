package io.github.acwilan.laravel4j.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** A local disk in a directory controlled exclusively by the application. */
public final class LocalStorage implements FileStorage {
    private final Path root;

    /** Creates a local storage disk rooted at the given directory. */
    public LocalStorage(Path root) throws IOException {
        this.root = Files.createDirectories(root).toRealPath();
    }

    /** {@inheritDoc} */
    @Override
    public void put(String key, byte[] contents, String contentType) throws IOException {
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
        try {
            Files.write(temporary, contents);
            Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** {@inheritDoc} */
    @Override
    public InputStream open(String key) throws IOException {
        Path target = resolve(key);
        if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) {
            throw new NoSuchFileException(key);
        }
        return Files.newInputStream(target, NOFOLLOW_LINKS);
    }

    /** {@inheritDoc} */
    @Override
    public void delete(String key) throws IOException {
        Path target = resolve(key);
        if (Files.isRegularFile(target, NOFOLLOW_LINKS)) {
            Files.deleteIfExists(target);
        }
    }

    private Path resolve(String key) throws IOException {
        Path path = root;
        for (String segment : StorageKey.validate(key).split("/")) {
            path = path.resolve(segment);
            if (Files.isSymbolicLink(path)) {
                throw new IOException("Symbolic links are not allowed in storage keys");
            }
        }
        return path;
    }
}
