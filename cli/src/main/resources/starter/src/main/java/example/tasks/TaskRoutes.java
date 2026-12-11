package example.tasks;

import io.github.acwilan.laravel4j.core.Authorization;
import io.github.acwilan.laravel4j.core.HttpException;
import io.github.acwilan.laravel4j.core.Request;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth;
import io.github.acwilan.laravel4j.core.SessionAuth.User;
import io.github.acwilan.laravel4j.core.Validation;
import io.github.acwilan.laravel4j.inertia.Inertia;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Registers the HTTP routes for viewing and changing tasks. */
final class TaskRoutes {
    private final Tasks tasks;
    private final Inertia inertia;
    private final Validation validation;

    private final SessionAuth auth;
    private final Authorization<User, TaskPolicy.Ability> authorization;

    TaskRoutes(Tasks tasks, Inertia inertia, Validation validation, SessionAuth auth,
               Authorization<User, TaskPolicy.Ability> authorization) {
        this.tasks = tasks;
        this.inertia = inertia;
        this.validation = validation;
        this.auth = auth;
        this.authorization = authorization;
    }

    void register(Router router) {
        router.get("/", request -> inertia.redirect(request, "/tasks"));
        router.group("/tasks", inertia.middleware(), routes -> {
            routes.get("/", this::index);
            routes.get("/new", this::newTask);
            routes.get("/{id}/edit", this::edit);
            routes.post("/", this::create);
            routes.patch("/{id}", this::update);
            routes.delete("/{id}", this::delete);
        });
    }

    private Response index(Request request) throws SQLException {
        var user = auth.currentUser(request);
        if (user.isEmpty()) {
            return inertia.redirect(request, "/sign-in");
        }
        long ownerId = user.get().id();
        var page = tasks.pageForOwner(ownerId, pageNumber(request));
        if (page.number() > 1 && page.tasks().isEmpty()) {
            return inertia.redirect(request, "/tasks");
        }
        return inertia.render(request, "Tasks/Index", Map.of(
                "tasks", page.tasks(), "pageNumber", page.number(), "hasNextPage", page.hasNext(),
                "taskCount", Inertia.defer(() -> tasks.countForOwner(ownerId))));
    }

    private static int pageNumber(Request request) {
        var values = request.query().getOrDefault("page", List.of("1"));
        if (values.size() == 1) {
            try {
                int page = Integer.parseInt(values.getFirst());
                if (page > 0) {
                    return page;
                }
            } catch (NumberFormatException ignored) {
                // Invalid page numbers share the same response.
            }
        }
        throw new HttpException(400, "Invalid page number");
    }

    private Response newTask(Request request) throws SQLException {
        if (auth.currentUser(request).isEmpty()) {
            return inertia.redirect(request, "/sign-in");
        }
        return inertia.render(request, "Tasks/Form", Map.of());
    }

    private Response edit(Request request) throws SQLException {
        Task task = authorizedTask(auth.currentUser(request), TaskPolicy.Ability.VIEW, taskId(request));
        return inertia.render(request, "Tasks/Form", Map.of("task", task));
    }

    private Response create(Request request) throws SQLException {
        User user = auth.currentUser(request).orElseThrow(() -> new HttpException(401, "Sign in required"));
        TaskInput input = request.json(TaskInput.class);
        if (isValidationOnly(request)) {
            return validateOnly(input);
        }
        Map<String, String> errors = validation.errors(input);
        if (!errors.isEmpty()) {
            return inertia.invalid(request, "/tasks/new", errors);
        }
        tasks.create(user.id(), input);
        return inertia.redirect(request, "/tasks");
    }

    private Response update(Request request) throws SQLException {
        var user = auth.currentUser(request);
        UUID id = authorizedTask(user, TaskPolicy.Ability.UPDATE, taskId(request)).id();
        TaskInput input = request.json(TaskInput.class);
        if (isValidationOnly(request)) {
            return validateOnly(input);
        }
        Map<String, String> errors = validation.errors(input);
        if (!errors.isEmpty()) {
            return inertia.invalid(request, "/tasks/" + id + "/edit", errors);
        }
        if (!tasks.update(id, user.orElseThrow().id(), input)) {
            throw missing();
        }
        return inertia.redirect(request, "/tasks");
    }

    private static boolean isValidationOnly(Request request) {
        return request.header("X-Validate-Only").filter("true"::equals).isPresent();
    }

    private Response validateOnly(TaskInput input) {
        validation.validate(input);
        return Response.empty(204);
    }

    private Response delete(Request request) throws SQLException {
        var user = auth.currentUser(request);
        UUID id = authorizedTask(user, TaskPolicy.Ability.DELETE, taskId(request)).id();
        if (!tasks.delete(id, user.orElseThrow().id())) {
            throw missing();
        }
        return inertia.redirect(request, "/tasks");
    }

    private Task authorizedTask(Optional<User> user, TaskPolicy.Ability ability, UUID id) {
        var resource = tasks.find(id).orElseThrow(TaskRoutes::missing);
        if (!authorization.allows(user, ability, resource)) {
            throw missing();
        }
        return resource.task();
    }

    private static UUID taskId(Request request) {
        String value = request.pathParam("id");
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // Malformed IDs and absent tasks share the same response.
        }
        throw missing();
    }

    private static HttpException missing() {
        return new HttpException(404, "Task not found");
    }
}
