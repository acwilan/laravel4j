package io.github.acwilan.laravel4j.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalStorageTest {
    @TempDir
    Path directory;

    @Test
    void storesReplacesAndDeletesAnUpload() throws Exception {
        // Given
        FileStorage disk = new LocalStorage(directory);
        String key = "uploads/attachment.bin";

        // When
        disk.put(key, new byte[]{1, 2}, null);
        disk.put(key, new byte[]{3}, "application/octet-stream");

        // Then
        try (var stream = disk.open(key)) {
            assertThat(stream.readAllBytes()).containsExactly(3);
        }

        // When
        disk.delete(key);
        disk.delete(key);

        // Then
        assertThatThrownBy(() -> disk.open(key)).isInstanceOf(NoSuchFileException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../outside", "a/../../outside", "/absolute", "a//b", "a\\b", "a/./b"})
    void rejectsInvalidKeys(String key) throws Exception {
        // Given
        FileStorage disk = new LocalStorage(directory);

        // When / Then
        assertThatThrownBy(() -> disk.put(key, new byte[]{1}, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesToFollowLinks() throws Exception {
        // Given
        FileStorage disk = new LocalStorage(directory.resolve("disk"));
        Path outside = Files.createDirectory(directory.resolve("outside"));
        Path file = Files.write(outside.resolve("file"), new byte[]{1});
        Files.createSymbolicLink(directory.resolve("disk/link"), outside);

        // When / Then
        assertThatThrownBy(() -> disk.open("link/file")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> disk.put("link/file", new byte[]{2}, null)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> disk.delete("link/file")).isInstanceOf(IOException.class);
        assertThat(Files.readAllBytes(file)).containsExactly(1);
    }
}
