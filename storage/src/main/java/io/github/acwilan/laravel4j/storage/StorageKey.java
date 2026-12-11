package io.github.acwilan.laravel4j.storage;

import java.util.regex.Pattern;

/** Validates file keys shared by local and S3 storage. */
final class StorageKey {
    private static final Pattern SEGMENT = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,254}");

    static String validate(String key) {
        if (key == null || key.length() > 1024) {
            throw new IllegalArgumentException("Storage key must contain at most 1024 characters");
        }
        for (String segment : key.split("/", -1)) {
            if (!SEGMENT.matcher(segment).matches() || segment.endsWith(".")) {
                throw new IllegalArgumentException("Invalid storage key segment");
            }
        }
        return key;
    }

    private StorageKey() {
    }
}
