package io.github.acwilan.laravel4j.core;

import jakarta.servlet.http.HttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Registers routes before {@link Application} startup. Routes match complete
 * path segments, preferring a literal over a parameter at the first point of
 * difference. The selected path returns 405 with an Allow header if it has no
 * matching method, and an unmatched path returns 404. HEAD falls back to GET
 * when there is no explicit HEAD handler for the selected path.
 * <p>Route names are unique across methods and groups. Use
 * {@link #url(String, Map)} to generate links to named routes.
 */
public final class Router {
    private static final Pattern PARAMETER = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9_]*)}");
    private static final Pattern METHOD = Pattern.compile("[A-Z]+");
    private static final Pattern LITERAL = Pattern.compile("[^{}?#%\\s]+");
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private final Map<List<String>, Map<String, Route>> routes = new LinkedHashMap<>();
    private final Map<String, List<String>> namedRoutes = new HashMap<>();
    private Broadcasting<?, ?> broadcasting;

    /**
     * Enables the WebSocket subscription endpoint at {@code /broadcasting}.
     *
     * @param broadcasting the broadcasting configuration
     * @throws IllegalStateException if broadcasting has already been configured
     */
    public void broadcasting(Broadcasting<?, ?> broadcasting) {
        if (this.broadcasting != null) {
            throw new IllegalStateException("Broadcasting is already configured");
        }
        this.broadcasting = Objects.requireNonNull(broadcasting);
    }

    /**
     * Registers an HTTP route.
     * Use a unique placeholder such as {@code {id}} for a whole path segment.
     *
     * @param method the HTTP method in uppercase ASCII letters
     * @param path the slash-prefixed pattern
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the method or pattern is invalid, or the method and pattern already exist
     */
    public void on(String method, String path, Handler handler) {
        register(method, path, null, handler);
    }

    /**
     * Registers a named HTTP route.
     * Use a unique placeholder such as {@code {id}} for a whole path segment.
     *
     * @param method the HTTP method in uppercase ASCII letters
     * @param path the slash-prefixed pattern
     * @param name the unique, nonblank route name
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the method or pattern is invalid, or the method and pattern already exist,
     or the name is blank or already registered
     */
    public void on(String method, String path, String name, Handler handler) {
        register(method, path, Objects.requireNonNull(name), handler);
    }

    /**
     * Registers a GET route.
     *
     * @param path the slash-prefixed pattern
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
     */
    public void get(String path, Handler handler) {
        on("GET", path, handler);
    }

    /**
     * Registers a named GET route.
     *
     * @param path the slash-prefixed pattern
     * @param name the unique, nonblank route name
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
     */
    public void get(String path, String name, Handler handler) {
        on("GET", path, name, handler);
    }

    /**
     * Registers a POST route.
     *
     * @param path the slash-prefixed pattern
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
     */
    public void post(String path, Handler handler) {
        on("POST", path, handler);
    }

    /**
     * Registers a named POST route.
     *
     * @param path the slash-prefixed pattern
     * @param name the unique, nonblank route name
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
     */
    public void post(String path, String name, Handler handler) {
        on("POST", path, name, handler);
    }

    /**
     * Registers a PATCH route.
     *
     * @param path the slash-prefixed pattern
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
     */
    public void patch(String path, Handler handler) {
        on("PATCH", path, handler);
    }

    /**
     * Registers a named PATCH route.
     *
     * @param path the slash-prefixed pattern
     * @param name the unique, nonblank route name
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
     */
    public void patch(String path, String name, Handler handler) {
        on("PATCH", path, name, handler);
    }

    /**
     * Registers a DELETE route.
     *
     * @param path the slash-prefixed pattern
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
     */
    public void delete(String path, Handler handler) {
        on("DELETE", path, handler);
    }

    /**
     * Registers a named DELETE route.
     *
     * @param path the slash-prefixed pattern
     * @param name the unique, nonblank route name
     * @param handler the handler to invoke
     * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
     */
    public void delete(String path, String name, Handler handler) {
        on("DELETE", path, name, handler);
    }

    /**
     * Registers the resource actions with conventional method and name suffixes.
     * For a base path of {@code /items} and a resource parameter of {@code id},
     * the routes are:
     * <ul>
     * <li>GET {@code /items} (.index), GET {@code /items/create} (.create),
     * and POST {@code /items} (.store)</li>
     * <li>GET {@code /items/{id}} (.show) and GET {@code /items/{id}/edit} (.edit)</li>
     * <li>PUT and PATCH {@code /items/{id}} (.update names the PUT route)</li>
     * <li>DELETE {@code /items/{id}} (.destroy)</li>
     * </ul>
     * All actions are validated before any are added.
     *
     * @param path the slash-prefixed pattern
     * @param name the nonblank prefix for the action names
     * @param parameter the member parameter name without braces
     * @param controller the action handlers
     * @throws IllegalArgumentException if a pattern or name is invalid or conflicts with an existing route
     */
    public void resource(String path, String name, String parameter, ResourceController controller) {
        registerResource(path, name, parameter, controller, List.of());
    }

    /**
     * Builds an origin-relative URL for a named route without path parameters.
     *
     * @param name the registered route name
     * @return the encoded path
     * @throws IllegalArgumentException if the name is unknown or the route requires parameters
     */
    public String url(String name) {
        return url(name, Map.of());
    }

    /**
     * Builds an origin-relative URL, percent-encoding parameter values as individual UTF-8 path segments.
     *
     * @param name the registered route name
     * @param parameters exactly the parameters declared by the route, with values converted using {@code toString()}
     * @return the encoded path
     * @throws IllegalArgumentException if the name is unknown, parameters are missing or extra, or a value
     is null, empty, {@code .}, or {@code ..}
     */
    public String url(String name, Map<String, ?> parameters) {
        List<String> template = namedRoutes.get(Objects.requireNonNull(name));
        if (template == null) {
            throw new IllegalArgumentException("Unknown route name: " + name);
        }
        StringBuilder url = new StringBuilder();
        int used = 0;
        for (String segment : template) {
            url.append('/');
            var parameter = PARAMETER.matcher(segment);
            if (parameter.matches()) {
                String key = parameter.group(1);
                Object value = parameters.get(key);
                if (value == null) {
                    throw new IllegalArgumentException("Missing path parameter: " + key);
                }
                String pathValue = value.toString();
                if (pathValue.isEmpty() || pathValue.equals(".") || pathValue.equals("..")) {
                    throw new IllegalArgumentException("Invalid path parameter: " + key);
                }
                appendEncodedSegment(url, pathValue, false);
                used++;
            } else {
                appendEncodedSegment(url, segment, true);
            }
        }
        if (used != parameters.size()) {
            throw new IllegalArgumentException("Unexpected path parameters for route: " + name);
        }
        return url.isEmpty() ? "/" : url.toString();
    }

    /**
     * Configures routes with a common path prefix and middleware.
     *
     * @param prefix the slash-prefixed group path, or {@code /} for no prefix
     * @param middleware the layer wrapping routes registered in the group
     * @param configure the callback invoked immediately to register group routes
     * @throws IllegalArgumentException if the prefix or a registration is invalid
     */
    public void group(String prefix, Middleware middleware, Consumer<Group> configure) {
        shape(prefix);
        configure.accept(new Group(prefix.equals("/") ? "" : prefix,
                List.of(middleware)));
    }

    private static void appendEncodedSegment(StringBuilder url, String segment, boolean literal) {
        for (byte value : segment.getBytes(StandardCharsets.UTF_8)) {
            if (value >= 'a' && value <= 'z' || value >= 'A' && value <= 'Z'
                    || value >= '0' && value <= '9' || "-._~".indexOf(value) >= 0
                    || literal && "!$&'()*+,:=@".indexOf(value) >= 0) {
                url.append((char) value);
            } else {
                url.append('%');
                HEX.toHexDigits(url, value);
            }
        }
    }

    private void register(String method, String path, String name, Handler handler) {
        Registration registration = checkedRegistration(method, path, name, handler);
        add(registration);
    }

    private Registration checkedRegistration(String method, String path, String name, Handler handler) {
        if (!METHOD.matcher(method).matches()) {
            throw new IllegalArgumentException("Invalid HTTP method: " + method);
        }
        List<String> shape = shape(path);
        if (routes.getOrDefault(shape, Map.of()).containsKey(method)) {
            throw new IllegalArgumentException("Duplicate route: " + method + " " + path);
        }
        if (name != null) {
            checkName(name);
            if (namedRoutes.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate route name: " + name);
            }
        }
        return new Registration(method, shape, name, new Route(segments(path), Objects.requireNonNull(handler)));
    }

    private static void checkName(String name) {
        if (name.isBlank()) {
            throw new IllegalArgumentException("Route names must not be blank");
        }
    }

    private void add(Registration registration) {
        routes.computeIfAbsent(registration.shape(), ignored -> new LinkedHashMap<>())
                .put(registration.method(), registration.route());
        if (registration.name() != null) {
            namedRoutes.put(registration.name(), registration.route().segments());
        }
    }

    private void registerResource(String path, String name, String parameter, ResourceController controller,
                                  List<Middleware> middleware) {
        checkName(Objects.requireNonNull(name));
        String placeholder = "{" + Objects.requireNonNull(parameter) + "}";
        if (!PARAMETER.matcher(placeholder).matches()) {
            throw new IllegalArgumentException("Invalid resource parameter: " + parameter);
        }
        String prefix = path.equals("/") ? "" : path;
        String member = prefix + "/" + placeholder;

        // Validate every action before publishing any routes or names.
        List<Registration> actions = List.of(
                checkedRegistration("GET", path, name + ".index", wrap(controller::index, middleware)),
                checkedRegistration("GET", prefix + "/create", name + ".create", wrap(controller::create, middleware)),
                checkedRegistration("POST", path, name + ".store", wrap(controller::store, middleware)),
                checkedRegistration("GET", member, name + ".show", wrap(controller::show, middleware)),
                checkedRegistration("GET", member + "/edit", name + ".edit", wrap(controller::edit, middleware)),
                checkedRegistration("PUT", member, name + ".update", wrap(controller::update, middleware)),
                checkedRegistration("PATCH", member, null, wrap(controller::update, middleware)),
                checkedRegistration("DELETE", member, name + ".destroy", wrap(controller::destroy, middleware)));
        actions.forEach(this::add);
    }

    private static Handler wrap(Handler handler, List<Middleware> middleware) {
        Objects.requireNonNull(handler);
        for (Middleware layer : middleware.reversed()) {
            Handler next = handler;
            handler = request -> layer.handle(request, next);
        }
        return handler;
    }

    /** A route registration within a prefix and middleware scope. */
    private record Registration(String method, List<String> shape, String name, Route route) {
    }

    private static List<String> shape(String path) {
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("Route paths must start with /: " + path);
        }
        Set<String> parameters = new HashSet<>();
        List<String> shape = new ArrayList<>();
        for (String segment : segments(path)) {
            var parameter = PARAMETER.matcher(segment);
            if (parameter.matches() && parameters.add(parameter.group(1))) {
                shape.add("{}");
            } else if (LITERAL.matcher(segment).matches() && !segment.equals(".") && !segment.equals("..")) {
                shape.add(segment);
            } else {
                throw new IllegalArgumentException("Invalid route path: " + path);
            }
        }
        return List.copyOf(shape);
    }

    private static List<String> segments(String path) {
        return path == null || path.equals("/") ? List.of() : List.of(path.substring(1).split("/", -1));
    }

    Broadcasting<?, ?> broadcasting() {
        return broadcasting;
    }

    Dispatch dispatcher() {
        List<PathRoutes> ordered = routes.entrySet().stream()
                .map(entry -> new PathRoutes(entry.getKey(), Map.copyOf(entry.getValue())))
                .sorted(PathRoutes::compareSpecificity)
                .toList();
        return servletRequest -> {
            List<String> path = segments(servletRequest.getPathInfo());
            for (PathRoutes candidate : ordered) {
                if (candidate.matches(path)) {
                    return candidate.handle(servletRequest, path);
                }
            }
            return Response.text(404, "Not Found");
        };
    }

    /** The selected handler and route parameters. */
    @FunctionalInterface
    interface Dispatch {
        Response handle(HttpServletRequest request) throws Exception;
    }

    /** A registered method, path pattern and handler. */
    private record Route(List<String> segments, Handler handler) {
        Response handle(HttpServletRequest request, List<String> path) throws Exception {
            Map<String, String> params = new HashMap<>();
            for (int index = 0; index < segments.size(); index++) {
                var parameter = PARAMETER.matcher(segments.get(index));
                if (parameter.matches()) {
                    params.put(parameter.group(1), path.get(index));
                }
            }
            return handler.handle(new Request(request, params));
        }
    }

    /** Compiled routes associated with a path pattern. */
    private record PathRoutes(List<String> shape, Map<String, Route> methods) {
        int compareSpecificity(PathRoutes other) {
            for (int index = 0; index < Math.min(shape.size(), other.shape.size()); index++) {
                int precedence = Boolean.compare(shape.get(index).equals("{}"), other.shape.get(index).equals("{}"));
                if (precedence != 0) {
                    return precedence;
                }
            }
            return Integer.compare(shape.size(), other.shape.size());
        }

        boolean matches(List<String> path) {
            if (shape.size() != path.size()) {
                return false;
            }
            for (int index = 0; index < shape.size(); index++) {
                String segment = shape.get(index);
                if (!segment.equals(path.get(index)) && !(segment.equals("{}") && !path.get(index).isEmpty())) {
                    return false;
                }
            }
            return true;
        }

        Response handle(HttpServletRequest request, List<String> path) throws Exception {
            Route route = methods.get(request.getMethod());
            if (route == null && request.getMethod().equals("HEAD")) {
                route = methods.get("GET");
            }
            if (route == null) {
                var allowed = new TreeSet<>(methods.keySet());
                if (allowed.contains("GET")) {
                    allowed.add("HEAD");
                }
                return Response.text(405, "Method Not Allowed").withHeader("Allow", String.join(", ", allowed));
            }
            return route.handle(request, path);
        }
    }

    /**
     * Registers routes during a {@link Router#group(String, Middleware, Consumer)}
     * callback. Nested groups extend the path and middleware chain. A route path
     * of {@code /} refers to the current group prefix. Route names are shared
     * across the router.
     */
    public final class Group {
        private final String prefix;
        private final List<Middleware> middleware;

        private Group(String prefix, List<Middleware> middleware) {
            this.prefix = prefix;
            this.middleware = middleware;
        }

        /**
         * Registers an HTTP route.
         * The route uses the group prefix and middleware.
         *
         * @param method the HTTP method in uppercase ASCII letters
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the method or pattern is invalid, or the method and pattern already exist
         */
        public void on(String method, String path, Handler handler) {
            register(method, join(path), null, wrap(handler, middleware));
        }

        /**
         * Registers a named HTTP route.
         * The route uses the group prefix and middleware.
         *
         * @param method the HTTP method in uppercase ASCII letters
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param name the unique, nonblank route name
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the method or pattern is invalid, or the method and pattern already exist,
     or the name is blank or already registered
         */
        public void on(String method, String path, String name, Handler handler) {
            register(method, join(path), Objects.requireNonNull(name), wrap(handler, middleware));
        }

        /**
         * Registers a GET route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
         */
        public void get(String path, Handler handler) {
            on("GET", path, handler);
        }

        /**
         * Registers a named GET route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param name the unique, nonblank route name
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
         */
        public void get(String path, String name, Handler handler) {
            on("GET", path, name, handler);
        }

        /**
         * Registers a POST route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
         */
        public void post(String path, Handler handler) {
            on("POST", path, handler);
        }

        /**
         * Registers a named POST route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param name the unique, nonblank route name
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
         */
        public void post(String path, String name, Handler handler) {
            on("POST", path, name, handler);
        }

        /**
         * Registers a PATCH route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
         */
        public void patch(String path, Handler handler) {
            on("PATCH", path, handler);
        }

        /**
         * Registers a named PATCH route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param name the unique, nonblank route name
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
         */
        public void patch(String path, String name, Handler handler) {
            on("PATCH", path, name, handler);
        }

        /**
         * Registers a DELETE route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist
         */
        public void delete(String path, Handler handler) {
            on("DELETE", path, handler);
        }

        /**
         * Registers a named DELETE route.
         * The route uses the group prefix and middleware.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param name the unique, nonblank route name
         * @param handler the handler to invoke
         * @throws IllegalArgumentException if the route pattern is invalid or the method and pattern already exist,
     or the name is blank or already registered
         */
        public void delete(String path, String name, Handler handler) {
            on("DELETE", path, name, handler);
        }

        /**
         * Registers resource actions under the group prefix and middleware.
         * See {@link Router#resource(String, String, String, ResourceController)}
         * for the route patterns and names.
         *
         * @param path the slash-prefixed pattern relative to the group prefix
         * @param name the nonblank prefix for the action names
         * @param parameter the member parameter name without braces
         * @param controller the action handlers
         * @throws IllegalArgumentException if a pattern or name is invalid or conflicts with an existing route
         */
        public void resource(String path, String name, String parameter, ResourceController controller) {
            registerResource(join(path), name, parameter, controller, middleware);
        }

        /**
         * Configures a subgroup whose middleware runs inside the parent middleware.
         *
         * @param path the slash-prefixed path relative to this group
         * @param layer the additional middleware layer
         * @param configure the callback invoked immediately to register subgroup routes
         * @throws IllegalArgumentException if the path or a registration is invalid
         */
        public void group(String path, Middleware layer, Consumer<Group> configure) {
            List<Middleware> layers = new ArrayList<>(middleware);
            layers.add(Objects.requireNonNull(layer));
            String joined = join(path);
            shape(joined);
            configure.accept(new Group(joined.equals("/") ? "" : joined, layers));
        }

        private String join(String path) {
            if (path.equals("/") && !prefix.isEmpty()) {
                return prefix;
            }
            if (!path.startsWith("/")) {
                throw new IllegalArgumentException("Grouped route paths must start with /: " + path);
            }
            return prefix + path;
        }
    }
}
