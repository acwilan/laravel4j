package io.github.acwilan.laravel4j.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImagesTest {
    @TempDir
    Path directory;

    @Test
    void fitsJpegFromStorageAndWritesPng() throws Exception {
        // Given
        FileStorage disk = new LocalStorage(directory);
        disk.put("photo.jpg", encode(new BufferedImage(60, 30, BufferedImage.TYPE_INT_RGB), "jpeg"), "image/jpeg");

        // When
        byte[] png = Images.read(disk, "photo.jpg").fit(20, 20).png();

        // Then
        var decoded = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(decoded.getWidth()).isEqualTo(20);
        assertThat(decoded.getHeight()).isEqualTo(10);
    }

    @Test
    void centersCoverCropAndPreservesAlpha() throws Exception {
        // Given
        var source = new BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, Color.RED.getRGB());
        source.setRGB(1, 0, Color.GREEN.getRGB());

        // When
        var result = Images.read(encode(source, "png")).cover(4, 4);

        // Then
        var decoded = ImageIO.read(new ByteArrayInputStream(result.png()));
        assertThat(decoded.getRGB(0, 0)).isEqualTo(Color.GREEN.getRGB());
        assertThat(decoded.getRGB(3, 3)).isZero();
    }

    @Test
    void rejectsUnrecognizedContent() {
        // Given
        byte[] invalid = {1, 2, 3};

        // When / Then
        assertThatThrownBy(() -> Images.read(invalid)).isInstanceOf(IOException.class);
    }

    @Test
    void rejectsUnsupportedFormats() throws Exception {
        // Given
        byte[] gif = encode(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "gif");

        // When / Then
        assertThatThrownBy(() -> Images.read(gif)).isInstanceOf(IOException.class).hasMessageContaining("JPEG and PNG");
    }

    @Test
    void rejectsOversizedEncodedInput() {
        // Given
        byte[] oversized = new byte[Images.MAX_INPUT_BYTES + 1];

        // When / Then
        assertThatThrownBy(() -> Images.read(oversized)).isInstanceOf(IOException.class).hasMessageContaining("bytes");
    }

    @ParameterizedTest
    @ValueSource(ints = {3000, 4097})
    void rejectsOversizedDimensionsBeforeDecoding(int width) throws Exception {
        // Given
        byte[] png = encode(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png");
        ByteBuffer.wrap(png).putInt(16, width).putInt(20, 3000);
        var crc = new CRC32();
        crc.update(png, 12, 17);
        ByteBuffer.wrap(png).putInt(29, (int) crc.getValue());

        // When / Then
        assertThatThrownBy(() -> Images.read(png)).isInstanceOf(IOException.class).hasMessageContaining("dimensions");
    }

    @Test
    void rejectsOversizedTransform() throws Exception {
        // Given
        var image = Images.read(encode(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png"));

        // When / Then
        assertThatThrownBy(() -> image.cover(4096, 4096)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }
}
