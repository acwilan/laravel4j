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

/**
 * Builds Inertia page and redirect responses from a Laravel4j {@link Request}.
 *
 * <p>Load and mount {@link ViteAssets} at startup, then apply {@link #middleware()} to the
 * routes that serve Inertia pages and handle their submissions. Use {@link #render(String, Map)}
 * for routes with predefined props and {@link #render(Request, String, Map)} to build props
 * for the current request. Return {@link #redirect(Request, String)} after successful mutations
 * or {@link #invalid(Request, String, Map)} to send field errors back to a page.
 *
 * @see <a href="https://laravel.com/php/docs/13.x/frontend#inertia">Laravel's introduction to Inertia</a>
 */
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

    /**
     * Creates an Inertia adapter that renders an HTML shell for the client to mount.
     *
     * @param assets the loaded Vite entry point, including its tags and manifest version
     * @param title the document title, escaped when inserted into HTML
     */
    public Inertia(ViteAssets assets, String title) {
        this(assets.version(), title, assets.htmlTags());
    }

    /**
     * Creates an Inertia adapter that asks a server-side renderer for initial HTML.
     * The adapter posts the page as JSON and expects a JSON response with a list of
     * {@code head} strings and a nonblank {@code body} string. Use a trusted renderer
     * because its markup is inserted into the document. If rendering fails, the adapter
     * returns the client-rendered shell.
     *
     * @param assets the loaded Vite entry point, including its tags and manifest version
     * @param title the fallback document title when the renderer supplies no title tag
     * @param ssrEndpoint the HTTP(S) URL that accepts page render requests
     * @throws IllegalArgumentException if the endpoint is invalid
     */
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

    /**
     * Wraps a page prop so its supplier runs each time the prop is included in a response.
     * A full visit includes lazy props. A partial reload can filter them out.
     *
     * @param supplier the computation to run when the prop is selected
     * @return a value to place in the page's props map
     * @throws NullPointerException if the supplier is null
     */
    public static Object lazy(Supplier<?> supplier) {
        return new LazyProp(Objects.requireNonNull(supplier));
    }

    /**
     * Defers a page prop to the {@code default} loading group.
     *
     * @param supplier the computation to run when a partial reload selects the prop
     * @return a value to place in the page's props map
     * @throws NullPointerException if the supplier is null
     * @see #defer(String, Supplier)
     */
    public static Object defer(Supplier<?> supplier) {
        return defer("default", supplier);
    }

    /**
     * Defers a page prop to a named loading group. Use deferred values as top-level
     * props. A full page response announces their names in {@code deferredProps}
     * without evaluating them. A matching partial reload evaluates the selected values.
     *
     * @param group the nonblank name used to group deferred props in the response
     * @param supplier the computation to run when a partial reload selects the prop
     * @return a value to place in the page's props map
     * @throws IllegalArgumentException if the group name is blank
     * @throws NullPointerException if the group or supplier is null
     */
    public static Object defer(String group, Supplier<?> supplier) {
        if (Objects.requireNonNull(group).isBlank()) {
            throw new IllegalArgumentException("Deferred prop group must be nonblank");
        }
        return new DeferredProp(group, Objects.requireNonNull(supplier));
    }

    /**
     * Creates middleware for CSRF and Inertia asset-version checks.
     *
     * <p>For methods other than {@code GET}, {@code HEAD}, and {@code OPTIONS}, the
     * client must send the page's {@code csrfToken} prop as {@code X-CSRF-Token}
     * with the existing session. A missing or incorrect token raises a
     * 403 {@link HttpException} before the handler runs.
     *
     * <p>An Inertia {@code GET} with a missing or mismatched {@code X-Inertia-Version}
     * receives a 409 response with {@code X-Inertia-Location} set to the requested
     * URL and {@code X-Inertia-Version} set to the current version. The client can
     * then reload the page. The route handler is bypassed, preserving flashed errors.
     *
     * @return middleware to apply to Inertia page and submission routes
     */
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

    /**
     * Builds a route handler that renders the selected page for each request.
     * The handler uses the supplied props map on every invocation.
     *
     * @param component the name the client uses to resolve the page component
     * @param props the predefined page props
     * @return a route handler that delegates to {@link #render(Request, String, Map)}
     */
    public Handler render(String component, Map<String, ?> props) {
        return request -> render(request, component, props);
    }

    /**
     * Renders the page as a 200 JSON response for {@code X-Inertia: true} or a 200
     * HTML document for a browser visit. Both representations carry the component,
     * props, request URL, and asset version. HTML includes the Vite asset tags and
     * uses server-rendered markup when available, with a client-rendered shell as fallback.
     * Both responses vary on {@code X-Inertia} and use {@code Cache-Control: no-store}.
     *
     * <p>On an Inertia visit with matching {@code X-Inertia-Partial-Component}, the
     * comma-separated {@code X-Inertia-Partial-Data} and {@code X-Inertia-Partial-Except}
     * headers select and exclude props, including dot-separated paths into nested maps.
     * An empty inclusion list selects all props by default. Exclusions take precedence.
     * The framework supplies the reserved {@code csrfToken} and {@code errors} props
     * on every response, including partial reloads.
     *
     * @param request the current request, whose session supplies CSRF and validation state
     * @param component the name the client uses to resolve the page component
     * @param props the page data, which can include {@link #lazy(Supplier) lazy}
     *              and {@link #defer(Supplier) deferred} values
     * @return the HTML document or Inertia JSON page
     */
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

    /**
     * Stores field errors in the session and redirects using {@link #redirect(Request, String)}.
     * A subsequent {@code GET} that renders the destination URL consumes the errors once.
     * Set {@code X-Inertia-Error-Bag} on the submission to nest the field messages under
     * that bag name in the page's {@code errors} prop.
     *
     * @param request the failed submission, whose session stores the errors
     * @param destination the application-relative path, with an optional query and no
     *                    fragment when the target page needs to consume the errors
     * @param errors the field names and their messages
     * @return the redirect response for the submission
     * @throws IllegalArgumentException if the destination is malformed or fails the local path check
     */
    public Response invalid(Request request, String destination, Map<String, String> errors) {
        requireLocal(destination);
        request.session().put(ERRORS_KEY, new ValidationErrors(
                destination, request.header(ERROR_BAG).orElse(""), Map.copyOf(errors)));
        return redirect(request, destination);
    }

    /**
     * Returns a 303 response with a {@code Location} header. For an Inertia visit
     * to a destination with a fragment, returns a 409 with {@code X-Inertia-Redirect}
     * so the client can navigate to the fragment. Prefetch requests use the 303 form.
     * Both responses vary on {@code X-Inertia} and use {@code Cache-Control: no-store}.
     *
     * @param request the current request, used to detect Inertia and prefetch visits
     * @param destination a URI starting with a single slash, optionally with a query or fragment
     * @return a redirect response or an Inertia redirect instruction
     * @throws IllegalArgumentException if the destination is malformed or fails the local path check
     */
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

    /**
     * A page prop evaluated when selected.
     *
     * @param supplier the computation that produces the value
     */
    private record LazyProp(Supplier<?> supplier) {
    }

    /**
     * A page prop announced on full visits and resolved on matching partial reloads.
     *
     * @param group the name advertised in the page's deferred prop metadata
     * @param supplier the computation that produces the value
     */
    private record DeferredProp(String group, Supplier<?> supplier) {
    }

    /**
     * Session state consumed when a GET renders the recorded destination.
     *
     * @param destination the request URL that may consume the errors
     * @param bag the client-supplied bag name, or an empty string for ungrouped errors
     * @param errors the field names and their messages
     */
    private record ValidationErrors(String destination, String bag, Map<String, String> errors) implements Serializable {
        Map<String, ?> pageErrors() {
            return bag.isEmpty() ? errors : Map.of(bag, errors);
        }
    }
}
