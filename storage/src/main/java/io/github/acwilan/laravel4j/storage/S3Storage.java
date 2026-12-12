package io.github.acwilan.laravel4j.storage;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.Objects;

/** An S3 disk using a caller-owned AWS SDK client. SDK failures propagate. */
public final class S3Storage implements FileStorage {
    private final S3Client client;
    private final String bucket;

    /** Uses the supplied S3 client and bucket for file storage. */
    public S3Storage(S3Client client, String bucket) {
        this.client = Objects.requireNonNull(client);
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("An S3 bucket is required");
        }
        this.bucket = bucket;
    }

    /** {@inheritDoc} */
    @Override
    public void put(String key, byte[] contents, String contentType) {
        String objectKey = StorageKey.validate(key);
        client.putObject(request -> request.bucket(bucket).key(objectKey).contentType(contentType),
                RequestBody.fromBytes(contents));
    }

    /** {@inheritDoc} */
    @Override
    public InputStream open(String key) throws IOException {
        String objectKey = StorageKey.validate(key);
        try {
            var response = client.getObject(request -> request.bucket(bucket).key(objectKey));
            return new FilterInputStream(response) {
                private boolean exhausted;

                @Override
                public int read() throws IOException {
                    int value = super.read();
                    exhausted = value == -1;
                    return value;
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    int count = super.read(bytes, offset, length);
                    exhausted = count == -1;
                    return count;
                }

                @Override
                public void close() throws IOException {
                    if (!exhausted) {
                        // The Apache transport otherwise drains the unread response on close.
                        response.abort();
                    }
                    super.close();
                }
            };
        } catch (NoSuchKeyException exception) {
            throw (NoSuchFileException) new NoSuchFileException(key).initCause(exception);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void delete(String key) {
        String objectKey = StorageKey.validate(key);
        client.deleteObject(request -> request.bucket(bucket).key(objectKey));
    }
}
