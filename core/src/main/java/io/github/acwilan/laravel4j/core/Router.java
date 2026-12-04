package io.github.acwilan.laravel4j.core;

import jakarta.servlet.http.HttpServletRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class Router {
    private static final Pattern PARAMETER = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9_]*)}");
    private static final Pattern METHOD = Pattern.compile("[A-Z]+");
    private static final Pattern LITERAL = Pattern.compile("[^{}?#%\\s]+");
    private final Map<List<String>, Map<String, Route>> routes = new LinkedHashMap<>();

    public void on(String method, String path, Handler handler) {
        register(method, path, Objects.requireNonNull(handler));
    }

    public void get(String path, Handler handler) {
        on("GET", path, handler);
    }

    public void post(String path, Handler handler) {
        on("POST", path, handler);
    }

    public void patch(String path, Handler handler) {
        on("PATCH", path, handler);
    }

    public void delete(String path, Handler handler) {
        on("DELETE", path, handler);
    }

    public void group(String prefix, Middleware middleware, Consumer<Group> configure) {
        shape(prefix);
        configure.accept(new Group(prefix.equals("/") ? "" : prefix,
                List.of(middleware)));
    }

    private void register(String method, String path, Handler handler) {
        if (!METHOD.matcher(method).matches()) {
            throw new IllegalArgumentException("Invalid HTTP method: " + method);
        }
        List<String> shape = shape(path);
        Map<String, Route> methods = routes.computeIfAbsent(shape, ignored -> new LinkedHashMap<>());
        if (methods.putIfAbsent(method, new Route(segments(path), handler)) != null) {
            throw new IllegalArgumentException("Duplicate route: " + method + " " + path);
        }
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

    @FunctionalInterface
    interface Dispatch {
        Response handle(HttpServletRequest request) throws Exception;
    }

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

    public final class Group {
        private final String prefix;
        private final List<Middleware> middleware;

        private Group(String prefix, List<Middleware> middleware) {
            this.prefix = prefix;
            this.middleware = middleware;
        }

        public void on(String method, String path, Handler handler) {
            Objects.requireNonNull(handler);
            for (Middleware layer : middleware.reversed()) {
                Handler next = handler;
                handler = request -> layer.handle(request, next);
            }
            register(method, join(path), handler);
        }

        public void get(String path, Handler handler) {
            on("GET", path, handler);
        }

        public void post(String path, Handler handler) {
            on("POST", path, handler);
        }

        public void patch(String path, Handler handler) {
            on("PATCH", path, handler);
        }

        public void delete(String path, Handler handler) {
            on("DELETE", path, handler);
        }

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
