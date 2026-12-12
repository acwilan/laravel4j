package io.github.acwilan.laravel4j.storage;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** Reads JPEG and PNG images and generates bounded, single-frame PNG derivatives. */
public final class Images {
    /** Maximum length of encoded image input in bytes. */
    public static final int MAX_INPUT_BYTES = 8 * 1024 * 1024;
    /** Maximum supported image width or height in pixels. */
    public static final int MAX_DIMENSION = 4096;
    /** Maximum supported total pixel count for image input. */
    public static final int MAX_PIXELS = 8_000_000;

    private final BufferedImage image;

    private Images(BufferedImage image) {
        this.image = image;
    }

    /** Decodes bounded image bytes. */
    public static Images read(byte[] input) throws IOException {
        return read(new ByteArrayInputStream(input));
    }

    /** Reads and decodes an image from a storage disk. */
    public static Images read(FileStorage disk, String key) throws IOException {
        try (var input = disk.open(key)) {
            return read(input);
        }
    }

    /** Reads a bounded image. The caller retains ownership of the stream. */
    public static Images read(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_INPUT_BYTES + 1);
        if (bytes.length > MAX_INPUT_BYTES) {
            throw new IOException("Image input exceeds " + MAX_INPUT_BYTES + " bytes");
        }
        try (var source = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(source);
            if (!readers.hasNext()) {
                throw new IOException("Unrecognized image");
            }
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png")) {
                    throw new IOException("Only JPEG and PNG images are supported");
                }
                reader.setInput(source, true, true);
                if (!allowedSize(reader.getWidth(0), reader.getHeight(0))) {
                    throw new IOException("Image dimensions exceed processing limits");
                }
                return new Images(reader.read(0));
            } finally {
                reader.dispose();
            }
        }
    }

    /** Returns the image width in pixels. */
    public int width() {
        return image.getWidth();
    }

    /** Returns the image height in pixels. */
    public int height() {
        return image.getHeight();
    }

    /** Scales to fit within the box, preserving aspect ratio and avoiding upscaling. */
    public Images fit(int maxWidth, int maxHeight) {
        requireSize(maxWidth, maxHeight);
        double scale = Math.min(1, Math.min((double) maxWidth / width(), (double) maxHeight / height()));
        int width = Math.max(1, (int) Math.round(width() * scale));
        int height = Math.max(1, (int) Math.round(height() * scale));
        return draw(0, 0, width(), height(), width, height);
    }

    /** Center-crops to the requested aspect ratio and scales to the exact dimensions. */
    public Images cover(int width, int height) {
        requireSize(width, height);
        int cropWidth = Math.max(1, Math.min(width(), (int) Math.round((double) height() * width / height)));
        int cropHeight = Math.max(1, Math.min(height(), (int) Math.round((double) width() * height / width)));
        return draw((width() - cropWidth) / 2, (height() - cropHeight) / 2, cropWidth, cropHeight, width, height);
    }

    /** Encodes the current image as PNG. */
    public byte[] png() throws IOException {
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output)) {
            throw new IOException("No PNG writer available");
        }
        return output.toByteArray();
    }

    private Images draw(int x, int y, int sourceWidth, int sourceHeight, int width, int height) {
        var result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, x, y, x + sourceWidth, y + sourceHeight, null);
        } finally {
            graphics.dispose();
        }
        return new Images(result);
    }

    private static void requireSize(int width, int height) {
        if (!allowedSize(width, height)) {
            throw new IllegalArgumentException("Target dimensions exceed image processing limits");
        }
    }

    private static boolean allowedSize(int width, int height) {
        return width > 0 && height > 0 && width <= MAX_DIMENSION && height <= MAX_DIMENSION
                && (long) width * height <= MAX_PIXELS;
    }
}
