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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Builds Inertia page and redirect responses from a Laravel4j {@link Request}. */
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
    private final SsrGateway ssr;

    /** Creates an Inertia adapter with client-side rendering. */
    public Inertia(ViteAssets assets, String title) {
        this(assets.version(), title, assets.htmlTags());
    }

    /** Creates an Inertia adapter with an optional server-side rendering endpoint. */
    public Inertia(ViteAssets assets, String title, URI ssrEndpoint) {
        this(assets.version(), title, assets.htmlTags(), new SsrGateway(ssrEndpoint));
    }

    Inertia(String assetVersion, String title, String assetTags) {
        this(assetVersion, title, assetTags, null);
    }

    Inertia(String assetVersion, String title, String assetTags, SsrGateway ssr) {
        this.assetVersion = Objects.requireNonNull(assetVersion);
        this.title = htmlEscape(title);
        this.assetTags = Objects.requireNonNull(assetTags);
        this.ssr = ssr;
    }

    /** Wraps a page prop in a supplier evaluated only when the prop is included. */
    public static Object lazy(Supplier<?> supplier) {
        return new LazyProp(Objects.requireNonNull(supplier));
    }

    /** Defers a page prop to the default group. */
    public static Object defer(Supplier<?> supplier) {
        return defer("default", supplier);
    }

    /** Defers a page prop to a named group. */
    public static Object defer(String group, Supplier<?> supplier) {
        if (Objects.requireNonNull(group).isBlank()) {
            throw new IllegalArgumentException("Deferred prop group must be nonblank");
        }
        return new DeferredProp(group, Objects.requireNonNull(supplier));
    }

    /** Creates middleware for the Inertia request protocol. */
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

    /** Builds a route handler that renders the selected page component. */
    public Handler render(String component, Map<String, ?> props) {
        return request -> render(request, component, props);
    }

    /** Renders a page as HTML or Inertia JSON according to the request. */
    public Response render(Request request, String component, Map<String, ?> props) {
        var session = request.session();
        boolean partial = isInertia(request)
                && request.header("X-Inertia-Partial-Component").filter(component::equals).isPresent();
        var only = partial ? propPaths(request, "X-Inertia-Partial-Data") : Set.<String>of();
        var except = partial ? propPaths(request, "X-Inertia-Partial-Except") : Set.<String>of();
        Map<String, List<String>> deferred = new LinkedHashMap<>();
        Map<String, Object> pageProps = new LinkedHashMap<>();
        props.forEach((key, value) -> {
            if (key.equals("errors") || key.equals("csrfToken")) {
                return;
            }
            if (value instanceof DeferredProp prop && !partial) {
                deferred.computeIfAbsent(prop.group(), ignored -> new ArrayList<>()).add(key);
            } else {
                selectProp(pageProps, key, key, value, only.isEmpty(), only, except);
            }
        });
        pageProps.put("csrfToken", session.getOrCreate(TOKEN_KEY, String.class, Inertia::newToken));
        pageProps.put("errors", session.take(ERRORS_KEY, ValidationErrors.class,
                        errors -> errors.destination().equals(request.url()) && request.method().equals("GET"))
                .map(ValidationErrors::pageErrors)
                .orElseGet(Map::of));

        Map<String, Object> page = new LinkedHashMap<>();
        page.put("component", component);
        page.put("props", pageProps);
        page.put("url", request.url());
        page.put("version", assetVersion);
        if (!deferred.isEmpty()) {
            page.put("deferredProps", deferred);
        }
        if (isInertia(request)) {
            return privatePage(Response.json(200, page).withHeader(HEADER, "true"));
        }

        var rendered = ssr == null ? null : ssr.render(page).orElse(null);
        String head = rendered == null ? "" : String.join("\n", rendered.head());
        String pageTitle = rendered != null && rendered.head().stream().anyMatch(tag -> tag.startsWith("<title"))
                ? "" : "<title>" + title + "</title>";
        String body = rendered == null ? clientBody(Json.write(page)) : rendered.body();
        String html = """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  %s
                  %s
                  %s
                </head>
                <body>
                  %s
                </body>
                </html>
                """.formatted(pageTitle, head, assetTags, body);
        return privatePage(Response.html(200, html)).withHeader("X-Content-Type-Options", "nosniff");
    }

    /** Flashes validation errors and redirects to the destination. */
    public Response invalid(Request request, String destination, Map<String, String> errors) {
        requireLocal(destination);
        request.session().put(ERRORS_KEY, new ValidationErrors(
                destination, request.header(ERROR_BAG).orElse(""), Map.copyOf(errors)));
        return redirect(request, destination);
    }

    /** Returns a redirect appropriate for the Inertia request. */
    public Response redirect(Request request, String destination) {
        URI uri = requireLocal(destination);
        if (uri.getRawFragment() != null && isInertia(request)
                && !request.header("Purpose").orElse("").equalsIgnoreCase("prefetch")) {
            return control("X-Inertia-Redirect", destination);
        }
        return privatePage(Response.redirect(destination));
    }

    static String htmlEscape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static Set<String> propPaths(Request request, String header) {
        return Arrays.stream(request.header(header).orElse("").split(","))
                .map(String::strip)
                .filter(path -> !path.isEmpty())
                .collect(Collectors.toSet());
    }

    private static void selectProp(Map<String, Object> result, String key, String path, Object value,
                                   boolean includeAll, Set<String> only, Set<String> except) {
        if (except.contains(path)) {
            return;
        }
        boolean include = includeAll || only.contains(path);
        boolean includeNested = only.stream().anyMatch(candidate -> candidate.startsWith(path + "."));
        if (!include && !includeNested) {
            return;
        }
        if (value instanceof LazyProp prop) {
            result.put(key, prop.supplier().get());
        } else if (value instanceof DeferredProp prop) {
            result.put(key, prop.supplier().get());
        } else if (value instanceof Map<?, ?> map && (!include
                || except.stream().anyMatch(candidate -> candidate.startsWith(path + ".")))) {
            Map<String, Object> selected = new LinkedHashMap<>();
            map.forEach((nestedKey, nestedValue) -> {
                String name = String.valueOf(nestedKey);
                selectProp(selected, name, path + "." + name, nestedValue, include, only, except);
            });
            if (include || !selected.isEmpty()) {
                result.put(key, selected);
            }
        } else if (include) {
            result.put(key, value);
        }
    }

    private static String clientBody(String json) {
        String embedded = json.replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
        return """
                <div id="app"></div>
                <script type="application/json" data-page="app">%s</script>
                """.formatted(embedded);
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

    /** A lazily evaluated page property. */
    private record LazyProp(Supplier<?> supplier) {
    }

    /** A deferred property and its loading group. */
    private record DeferredProp(String group, Supplier<?> supplier) {
    }

    /** A validation error bag stored for a subsequent request. */
    private record ValidationErrors(String destination, String bag, Map<String, String> errors) implements Serializable {
        Map<String, ?> pageErrors() {
            return bag.isEmpty() ? errors : Map.of(bag, errors);
        }
    }
}
