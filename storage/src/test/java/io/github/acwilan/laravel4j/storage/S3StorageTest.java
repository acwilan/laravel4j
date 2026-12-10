package io.github.acwilan.laravel4j.storage;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class S3StorageTest {
    @Test
    void uploadsFetchesAndDeletesThroughAnS3Endpoint() throws Exception {
        // Given
        var contents = new AtomicReference<byte[]>();
        var mediaType = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/test-bucket/uploads/photo.png", exchange -> {
            try (exchange) {
                switch (exchange.getRequestMethod()) {
                    case "PUT" -> {
                        contents.set(exchange.getRequestBody().readAllBytes());
                        mediaType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                        exchange.sendResponseHeaders(200, -1);
                    }
                    case "GET" -> {
                        byte[] stored = contents.get();
                        if (stored == null) {
                            byte[] error = "<Error><Code>NoSuchKey</Code></Error>".getBytes(UTF_8);
                            exchange.sendResponseHeaders(404, error.length);
                            exchange.getResponseBody().write(error);
                        } else {
                            exchange.sendResponseHeaders(200, stored.length);
                            exchange.getResponseBody().write(stored);
                        }
                    }
                    case "DELETE" -> {
                        contents.set(null);
                        exchange.sendResponseHeaders(204, -1);
                    }
                    default -> exchange.sendResponseHeaders(405, -1);
                }
            }
        });
        server.start();
        try (var client = S3Client.builder()
                .region(Region.US_EAST_1)
                .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .serviceConfiguration(config -> config.pathStyleAccessEnabled(true).chunkedEncodingEnabled(false))
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .credentialsProvider(() -> AwsBasicCredentials.create("test-key", "test-secret"))
                .build()) {
            FileStorage disk = new S3Storage(client, "test-bucket");
            String key = "uploads/photo.png";

            // When
            disk.put(key, new byte[]{1, 2, 3}, "image/png");

            // Then
            assertThat(mediaType.get()).isEqualTo("image/png");
            try (var stream = disk.open(key)) {
                assertThat(stream.readAllBytes()).containsExactly(1, 2, 3);
            }

            // When
            disk.delete(key);

            // Then
            assertThatThrownBy(() -> disk.open(key)).isInstanceOf(NoSuchFileException.class);
        } finally {
            server.stop(0);
        }
    }
}
