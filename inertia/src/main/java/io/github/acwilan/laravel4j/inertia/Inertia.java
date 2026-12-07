package io.github.acwilan.laravel4j.inertia;

import io.github.acwilan.laravel4j.core.Handler;
import io.github.acwilan.laravel4j.core.HttpException;
import io.github.acwilan.laravel4j.core.Json;
import io.github.acwilan.laravel4j.core.Middleware;
import io.github.acwilan.laravel4j.core.Request;
import io.github.acwilan.laravel4j.core.Response;

import java.io.Serializable;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Inertia {
    private static final String HEADER = "X-Inertia";
    private static final String VERSION = "X-Inertia-Version";
    private static final String ERROR_BAG = "X-Inertia-Error-Bag";
    private static final String CSRF_HEADER = "X-CSRF-Token";
    private static final String TOKEN_KEY = Inertia.class.getName() + ".csrf";
    private static final String ERRORS_KEY = Inertia.class.getName() + ".validation";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String assetVersion;
    private final String title;
    private final String assetTags;

    public Inertia(ViteAssets assets, String title) {
        this(assets.version(), title, assets.htmlTags());
    }

    Inertia(String assetVersion, String title, String assetTags) {
        this.assetVersion = Objects.requireNonNull(assetVersion);
        this.title = htmlEscape(title);
        this.assetTags = Objects.requireNonNull(assetTags);
    }

    public Middleware middleware() {
        return (request, next) -> {
            if (!SAFE_METHODS.contains(request.method())) {
                requireCsrfToken(request);
            }
            if (request.method().equals("GET") && isInertia(request)
                    && !assetVersion.equals(request.header(VERSION).orElse(""))) {
                return control("X-Inertia-Location", request.url()).withHeader(VERSION, assetVersion);
            }
            return next.handle(request);
        };
    }

    public Handler render(String component, Map<String, ?> props) {
        return request -> render(request, component, props);
    }

    public Response render(Request request, String component, Map<String, ?> props) {
        var session = request.session();
        Map<String, Object> pageProps = new LinkedHashMap<>(props);
        pageProps.put("csrfToken", session.getOrCreate(TOKEN_KEY, String.class, Inertia::newToken));
        pageProps.put("errors", session.take(ERRORS_KEY, ValidationErrors.class,
                        errors -> errors.destination().equals(request.url()) && request.method().equals("GET"))
                .map(ValidationErrors::pageErrors)
                .orElseGet(Map::of));

        var page = new Page(component, pageProps, request.url(), assetVersion);
        if (isInertia(request)) {
            return privatePage(Response.json(200, page).withHeader(HEADER, "true"));
        }

        String embedded = Json.write(page)
                .replace("<", "\\u003c")
                .replace(">", "\\u003e")
                .replace("&", "\\u0026");
        String html = """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>%s</title>
                  %s
                </head>
                <body>
                  <div id="app"></div>
                  <script type="application/json" data-page="app">%s</script>
                </body>
                </html>
                """.formatted(title, assetTags, embedded);
        return privatePage(Response.html(200, html)).withHeader("X-Content-Type-Options", "nosniff");
    }

    public Response invalid(Request request, String destination, Map<String, String> errors) {
        requireLocal(destination);
        request.session().put(ERRORS_KEY, new ValidationErrors(
                destination, request.header(ERROR_BAG).orElse(""), Map.copyOf(errors)));
        return redirect(request, destination);
    }

    public Response redirect(Request request, String destination) {
        URI uri = requireLocal(destination);
        if (uri.getRawFragment() != null && isInertia(request)
                && !request.header("Purpose").orElse("").equalsIgnoreCase("prefetch")) {
            return control("X-Inertia-Redirect", destination);
        }
        return privatePage(Response.redirect(destination));
    }

    private static URI requireLocal(String destination) {
        URI uri = URI.create(destination);
        if (!destination.startsWith("/") || destination.startsWith("//") || uri.isAbsolute()) {
            throw new IllegalArgumentException("Expected an application-relative redirect destination");
        }
        return uri;
    }

    private static Response control(String header, String value) {
        return privatePage(Response.empty(409).withHeader(header, value));
    }

    private static Response privatePage(Response response) {
        return response.withHeader("Vary", HEADER).withHeader("Cache-Control", "no-store");
    }

    private static boolean isInertia(Request request) {
        return request.header(HEADER).filter("true"::equalsIgnoreCase).isPresent();
    }

    private static void requireCsrfToken(Request request) {
        String submitted = request.header(CSRF_HEADER).orElse("");
        boolean valid = request.existingSession()
                .flatMap(session -> session.get(TOKEN_KEY, String.class))
                .filter(expected -> MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        submitted.getBytes(StandardCharsets.UTF_8)))
                .isPresent();
        if (!valid) {
            throw new HttpException(403, "Invalid CSRF token");
        }
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String htmlEscape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private record Page(String component, Map<String, Object> props, String url, String version) {
    }

    private record ValidationErrors(String destination, String bag, Map<String, String> errors) implements Serializable {
        Map<String, ?> pageErrors() {
            return bag.isEmpty() ? errors : Map.of(bag, errors);
        }
    }
}
