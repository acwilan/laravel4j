package io.github.acwilan.laravel4j.inertia;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLConnection;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Loads a packaged Vite production build from the classpath. Call {@link #load}
 * at startup with the build's resource root and browser entry, then call {@link #mount}
 * to serve the assets. Pass the result to {@link Inertia} for the entry script,
 * stylesheets, and manifest-based asset version, or to {@link Views} for asset
 * lookups from FreeMarker templates.
 *
 * @see <a href="https://laravel.com/php/docs/13.x/vite">Laravel's Vite guide</a>
 */
public final class ViteAssets {
    private static final Pattern FILE_NAME = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9._-]*");

    private final ClassLoader resources;
    private final String resourceRoot;
    private final JsonNode entries;
    private final String version;
    private final String htmlTags;

    /**
     * Reads {@code .vite/manifest.json} under the resource root. Generates a module
     * script tag for the entry and stylesheet tags for its CSS and the CSS of its
     * static imports. The SHA-256 digest of the manifest is the asset version.
     *
     * @param resources the class loader providing the build output
     * @param resourceRoot the classpath directory containing the manifest and assets
     * @param entry the manifest key for the browser entry point
     * @return the loaded asset resolver and route configuration
     * @throws IOException if the manifest cannot be read or parsed, a required entry
     *                     is missing, or an entry script or stylesheet path is invalid
     */
    public static ViteAssets load(ClassLoader resources, String resourceRoot, String entry) throws IOException {
        byte[] manifest;
        try (InputStream stream = resources.getResourceAsStream(resourceRoot + "/.vite/manifest.json")) {
            if (stream == null) {
                throw new IOException("Vite build manifest is missing from " + resourceRoot);
            }
            manifest = stream.readAllBytes();
        }
        JsonNode entries = Json.read(manifest, JsonNode.class);
        var css = new LinkedHashSet<String>();
        collectCss(entries, entry, new HashSet<>(), css);
        StringBuilder tags = new StringBuilder();
        for (String file : css) {
            tags.append("<link rel=\"stylesheet\" href=\"/").append(file).append("\">\n");
        }
        tags.append("<script type=\"module\" src=\"/")
                .append(assetPath(entries.path(entry).path("file").asText()))
                .append("\"></script>");
        return new ViteAssets(resources, resourceRoot, entries, digest(manifest), tags.toString());
    }

    /**
     * Resolves a manifest key to a root-relative URL under {@code /assets/}.
     *
     * @param source the source asset's key in the Vite manifest
     * @return the public URL of the built asset
     * @throws IOException if the manifest entry is missing or its output path is invalid
     */
    public String url(String source) throws IOException {
        JsonNode entry = entries.path(source);
        if (!entry.isObject()) {
            throw new IOException("Missing Vite manifest entry: " + source);
        }
        return "/" + assetPath(entry.path("file").asText());
    }

    /**
     * Registers {@code GET /assets/{file}} for files in the build's classpath asset
     * directory. Found files receive immutable public caching for one year.
     * Invalid filenames and missing files return 404.
     *
     * @param router the router on which to register the asset route
     */
    public void mount(Router router) {
        router.get("/assets/{file}", request -> {
            String file = request.pathParam("file");
            if (FILE_NAME.matcher(file).matches()) {
                try (InputStream stream = resources.getResourceAsStream(resourceRoot + "/assets/" + file)) {
                    if (stream != null) {
                        return Response.bytes(200, contentType(file), stream.readAllBytes())
                                .withHeader("X-Content-Type-Options", "nosniff")
                                .withHeader("Cache-Control", "public, max-age=31536000, immutable");
                    }
                }
            }
            return Response.text(404, "Not Found");
        });
    }

    String version() {
        return version;
    }

    String htmlTags() {
        return htmlTags;
    }

    private ViteAssets(ClassLoader resources, String resourceRoot, JsonNode entries, String version,
                       String htmlTags) {
        this.resources = resources;
        this.resourceRoot = resourceRoot;
        this.entries = entries;
        this.version = version;
        this.htmlTags = htmlTags;
    }

    private static void collectCss(JsonNode entries, String entry, Set<String> seen, Set<String> css)
            throws IOException {
        if (!seen.add(entry)) {
            return;
        }
        JsonNode chunk = entries.path(entry);
        if (!chunk.isObject()) {
            throw new IOException("Missing Vite manifest entry: " + entry);
        }
        for (JsonNode file : chunk.path("css")) {
            css.add(assetPath(file.asText()));
        }
        for (JsonNode imported : chunk.path("imports")) {
            collectCss(entries, imported.asText(), seen, css);
        }
    }

    private static String assetPath(String path) throws IOException {
        if (!path.startsWith("assets/") || !FILE_NAME.matcher(path.substring("assets/".length())).matches()) {
            throw new IOException("Invalid asset path in Vite manifest: " + path);
        }
        return path;
    }

    private static String contentType(String file) {
        if (file.endsWith(".js") || file.endsWith(".mjs")) {
            return "text/javascript; charset=utf-8";
        }
        if (file.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (file.endsWith(".svg")) {
            return "image/svg+xml";
        }
        String guessed = URLConnection.guessContentTypeFromName(file);
        return guessed == null ? "application/octet-stream" : guessed;
    }

    private static String digest(byte[] manifest) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(manifest));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
