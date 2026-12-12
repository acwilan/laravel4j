package io.github.acwilan.laravel4j.core;

import java.util.Objects;
import java.util.regex.Pattern;

/** Truncates text at Unicode extended grapheme cluster boundaries. */
public final class UnicodeText {
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    /**
     * Keeps up to {@code maxGraphemes} extended grapheme clusters from the input
     * and appends {@code suffix} only if text was omitted. The suffix is outside
     * the limit. A zero limit keeps none of the input.
     *
     * @param text the input text
     * @param maxGraphemes the maximum number of input grapheme clusters to retain
     * @param suffix the text to append after truncation
     * @return the original text if within the limit, otherwise the retained prefix and suffix
     * @throws IllegalArgumentException if the limit is negative
     * @throws NullPointerException if the text or suffix is null
     */
    public static String truncate(String text, int maxGraphemes, String suffix) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(suffix, "suffix");
        if (maxGraphemes < 0) {
            throw new IllegalArgumentException("maxGraphemes must be non-negative");
        }

        var matcher = GRAPHEME.matcher(text);
        int end = 0;
        for (int count = 0; count < maxGraphemes && matcher.find(); count++) {
            end = matcher.end();
        }
        return end == text.length() ? text : text.substring(0, end) + suffix;
    }

    private UnicodeText() {
    }
}
