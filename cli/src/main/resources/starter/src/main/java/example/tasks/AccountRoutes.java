package example.tasks;

import io.github.acwilan.laravel4j.core.Request;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth;
import io.github.acwilan.laravel4j.inertia.Inertia;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Map;

final class AccountRoutes {
    private final SessionAuth auth;
    private final Inertia inertia;

    AccountRoutes(SessionAuth auth, Inertia inertia) {
        this.auth = auth;
        this.inertia = inertia;
    }

    void register(Router router) {
        router.group("/", inertia.middleware(), routes -> {
            routes.get("/sign-in", inertia.render("Account/Form", Map.of("register", false)));
            routes.get("/register", inertia.render("Account/Form", Map.of("register", true)));
            routes.post("/sign-in", request -> submit(request, false));
            routes.post("/register", request -> submit(request, true));
            routes.post("/sign-out", request -> {
                auth.signOut(request);
                return inertia.redirect(request, "/sign-in");
            });
        });
    }

    private Response submit(Request request, boolean register) throws SQLException {
        var input = request.json(Credentials.class);
        String path = register ? "/register" : "/sign-in";
        if (input.email() == null || input.email().isBlank() || input.password() == null
                || input.password().length == 0) {
            return inertia.invalid(request, path, Map.of("email", "Enter your email and password."));
        }

        try {
            var user = register ? auth.register(request, input.email(), input.password())
                    : auth.signIn(request, input.email(), input.password());
            if (user.isEmpty()) {
                String message = register ? "This email is already registered." : "Invalid email or password.";
                return inertia.invalid(request, path, Map.of("email", message));
            }
            return inertia.redirect(request, "/tasks");
        } finally {
            Arrays.fill(input.password(), '\0');
        }
    }

    private record Credentials(String email, char[] password) {}
}
