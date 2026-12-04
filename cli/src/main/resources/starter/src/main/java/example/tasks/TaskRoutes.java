package example.tasks;

import io.github.acwilan.laravel4j.core.HttpException;
import io.github.acwilan.laravel4j.core.Request;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.Validation;
import io.github.acwilan.laravel4j.inertia.Inertia;

import java.util.Map;
import java.util.UUID;

final class TaskRoutes {
    private final Tasks tasks;
    private final Inertia inertia;
    private final Validation validation;

    TaskRoutes(Tasks tasks, Inertia inertia, Validation validation) {
        this.tasks = tasks;
        this.inertia = inertia;
        this.validation = validation;
    }

    void register(Router router) {
        router.get("/", request -> inertia.redirect(request, "/tasks"));
        router.group("/tasks", inertia.middleware(), routes -> {
            routes.get("/", this::index);
            routes.get("/new", inertia.render("Tasks/Form", Map.of()));
            routes.get("/{id}/edit", this::edit);
            routes.post("/", this::create);
            routes.patch("/{id}", this::update);
            routes.delete("/{id}", this::delete);
        });
    }

    private Response index(Request request) {
        return inertia.render(request, "Tasks/Index", Map.of("tasks", tasks.all()));
    }

    private Response edit(Request request) {
        Task task = tasks.find(taskId(request)).orElseThrow(TaskRoutes::missing);
        return inertia.render(request, "Tasks/Form", Map.of("task", task));
    }

    private Response create(Request request) {
        TaskInput input = request.json(TaskInput.class);
        Map<String, String> errors = validation.errors(input);
        if (!errors.isEmpty()) {
            return inertia.invalid(request, "/tasks/new", errors);
        }
        tasks.create(input);
        return inertia.redirect(request, "/tasks");
    }

    private Response update(Request request) {
        UUID id = taskId(request);
        TaskInput input = request.json(TaskInput.class);
        Map<String, String> errors = validation.errors(input);
        if (!errors.isEmpty()) {
            tasks.find(id).orElseThrow(TaskRoutes::missing);
            return inertia.invalid(request, "/tasks/" + id + "/edit", errors);
        }
        if (!tasks.update(id, input)) {
            throw missing();
        }
        return inertia.redirect(request, "/tasks");
    }

    private Response delete(Request request) {
        if (!tasks.delete(taskId(request))) {
            throw missing();
        }
        return inertia.redirect(request, "/tasks");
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
