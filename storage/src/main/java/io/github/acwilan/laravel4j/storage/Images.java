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

/**
 * Decodes the first frame of a JPEG or PNG with Java Image I/O and ignores
 * orientation metadata. The encoded input is bounded by {@link #MAX_INPUT_BYTES}.
 * Source images and requested transform boxes must satisfy both
 * {@link #MAX_DIMENSION} and {@link #MAX_PIXELS}.
 */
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

    /**
     * Decodes a JPEG or PNG from memory.
     *
     * @param input encoded image bytes
     * @return the decoded image
     * @throws IOException if decoding fails or the image violates the format or size limits
     */
    public static Images read(byte[] input) throws IOException {
        return read(new ByteArrayInputStream(input));
    }

    /**
     * Reads and decodes an image from a storage disk, closing the opened stream.
     *
     * @param disk storage disk containing the image
     * @param key relative key of the encoded image
     * @return the decoded image
     * @throws IllegalArgumentException if the storage key is invalid
     * @throws IOException if opening, reading, decoding, or closing fails or the image exceeds a limit
     */
    public static Images read(FileStorage disk, String key) throws IOException {
        try (var input = disk.open(key)) {
            return read(input);
        }
    }

    /**
     * Reads up to {@link #MAX_INPUT_BYTES} plus one byte to check the encoded size.
     * The caller retains ownership of the stream.
     *
     * @param input stream positioned at the start of the encoded image
     * @return the decoded image
     * @throws IOException if reading or decoding fails or the image violates the format or size limits
     */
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

    /**
     * Reports the current image width.
     *
     * @return width in pixels
     */
    public int width() {
        return image.getWidth();
    }

    /**
     * Reports the current image height.
     *
     * @return height in pixels
     */
    public int height() {
        return image.getHeight();
    }

    /**
     * Scales to fit within the box, preserving aspect ratio and avoiding upscaling.
     *
     * @param maxWidth positive upper bound on width in pixels
     * @param maxHeight positive upper bound on height in pixels
     * @return a new image within the requested bounds
     * @throws IllegalArgumentException if the box has nonpositive dimensions or exceeds the dimension or pixel limit
     */
    public Images fit(int maxWidth, int maxHeight) {
        requireSize(maxWidth, maxHeight);
        double scale = Math.min(1, Math.min((double) maxWidth / width(), (double) maxHeight / height()));
        int width = Math.max(1, (int) Math.round(width() * scale));
        int height = Math.max(1, (int) Math.round(height() * scale));
        return draw(0, 0, width(), height(), width, height);
    }

    /**
     * Center-crops to the requested aspect ratio and scales to the exact dimensions.
     * Scaling may enlarge the cropped image.
     *
     * @param width positive output width in pixels
     * @param height positive output height in pixels
     * @return a new image of the requested size
     * @throws IllegalArgumentException if the box has nonpositive dimensions or exceeds the dimension or pixel limit
     */
    public Images cover(int width, int height) {
        requireSize(width, height);
        int cropWidth = Math.max(1, Math.min(width(), (int) Math.round((double) height() * width / height)));
        int cropHeight = Math.max(1, Math.min(height(), (int) Math.round((double) width() * height / width)));
        return draw((width() - cropWidth) / 2, (height() - cropHeight) / 2, cropWidth, cropHeight, width, height);
    }

    /**
     * Encodes the current image as PNG.
     *
     * @return encoded PNG bytes
     * @throws IOException if no PNG writer is available or encoding fails
     */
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
