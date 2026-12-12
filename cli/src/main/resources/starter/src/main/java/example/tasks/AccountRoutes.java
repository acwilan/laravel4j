package example.tasks;

import io.github.acwilan.laravel4j.core.AccountLinks;
import io.github.acwilan.laravel4j.core.Request;
import io.github.acwilan.laravel4j.core.Response;
import io.github.acwilan.laravel4j.core.Router;
import io.github.acwilan.laravel4j.core.SessionAuth;
import io.github.acwilan.laravel4j.inertia.Inertia;
import io.github.acwilan.laravel4j.messaging.MailMessage;
import io.github.acwilan.laravel4j.messaging.MailTransport;
import jakarta.mail.MessagingException;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Registers sign-in, registration and account-link routes for the Tasks app. */
final class AccountRoutes implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(AccountRoutes.class.getName());
    private static final String RESET_SENT = "If an account exists for that email, a reset link is on its way.";
    private static final String INVALID_LINK = "This link is invalid or has expired.";
    private final ThreadPoolExecutor delivery = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardPolicy());
    private final SessionAuth auth;
    private final Inertia inertia;

    private final AccountLinks links;
    private final String origin;
    private final MailTransport mailer;

    AccountRoutes(SessionAuth auth, AccountLinks links, Inertia inertia, String origin, MailTransport mailer) {
        this.auth = auth;
        this.links = links;
        this.inertia = inertia;
        this.origin = origin;
        this.mailer = mailer;
    }

    @Override
    public void close() {
        delivery.shutdownNow();
    }

    void register(Router router) {
        router.group("/", inertia.middleware(), routes -> {
            routes.get("/sign-in", inertia.render("Account/Form", Map.of("register", false)));
            routes.get("/register", inertia.render("Account/Form", Map.of("register", true)));
            routes.post("/sign-in", request -> submit(request, false));
            routes.post("/register", request -> submit(request, true));
            routes.get("/forgot-password", request -> recovery(request, "forgot", ""));
            routes.get("/forgot-password/sent", request -> recovery(request, "forgot", RESET_SENT));
            routes.post("/forgot-password", this::requestReset);
            routes.get("/reset-password", request -> recovery(request, "reset", ""));
            routes.post("/reset-password", this::reset);
            routes.get("/reset-password/complete", request -> recovery(request, "complete", "Password updated."));
            routes.get("/verify-email", request -> recovery(request, "verify", ""));
            routes.post("/verify-email", this::verify);
            routes.get("/verify-email/complete", request -> recovery(request, "complete", "Email verified."));
            routes.get("/email-status", this::emailStatus);
            routes.get("/email-status/sent", request -> emailStatus(request, "A verification link is on its way."));
            routes.post("/email-status", request -> {
                var user = auth.currentUser(request);
                if (user.isEmpty()) {
                    return inertia.redirect(request, "/sign-in");
                }
                sendVerification(user.get());
                return inertia.redirect(request, "/email-status/sent");
            });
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
            if (register) {
                sendVerification(user.orElseThrow());
            }
            return inertia.redirect(request, "/tasks");
        } finally {
            Arrays.fill(input.password(), '\0');
        }
    }

    private Response requestReset(Request request) {
        String email = request.json(ResetRequest.class).email();
        if (email != null && !email.isBlank() && email.length() <= 254) {
            String recipient = email.strip().toLowerCase(Locale.ROOT);
            deliver(recipient, "Reset your password", "/reset-password",
                    () -> links.issuePasswordReset(recipient));
        }
        return inertia.redirect(request, "/forgot-password/sent");
    }

    private Response reset(Request request) throws SQLException {
        var input = request.json(Reset.class);
        if (input.password() == null || input.password().length == 0) {
            return inertia.invalid(request, "/reset-password", Map.of("password", "Enter a new password."));
        }
        try {
            return links.resetPassword(input.token(), input.password())
                    ? inertia.redirect(request, "/reset-password/complete")
                    : inertia.invalid(request, "/reset-password", Map.of("token", INVALID_LINK));
        } finally {
            Arrays.fill(input.password(), '\0');
        }
    }

    private Response verify(Request request) throws SQLException {
        return links.verifyEmail(request.json(Verification.class).token())
                ? inertia.redirect(request, "/verify-email/complete")
                : inertia.invalid(request, "/verify-email", Map.of("token", INVALID_LINK));
    }

    private Response emailStatus(Request request) throws SQLException {
        return emailStatus(request, "");
    }

    private Response emailStatus(Request request, String message) throws SQLException {
        var user = auth.currentUser(request);
        if (user.isEmpty()) {
            return inertia.redirect(request, "/sign-in");
        }
        return links.emailVerified(user.get())
                ? recovery(request, "complete", "Email verified.")
                : recovery(request, "resend", message);
    }

    private Response recovery(Request request, String mode, String message) {
        return inertia.render(request, "Account/Recovery", Map.of("mode", mode, "message", message)).withHeader("Cache-Control", "no-store").withHeader("Referrer-Policy", "no-referrer");
    }

    private void sendVerification(SessionAuth.User user) {
        deliver(user.email(), "Verify your email", "/verify-email", () -> links.issueEmailVerification(user));
    }

    private void deliver(String email, String subject, String path, Link link) {
        delivery.execute(() -> {
            try {
                var token = link.issue();
                if (token.isPresent()) {
                    mailer.send(new MailMessage(email, subject, subject + " by opening this link:\n\n"
                            + origin + path + "#" + token.get() + "\n"));
                }
            } catch (SQLException | MessagingException | RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "Account email could not be delivered");
            }
        });
    }

    /** Issues an account link for a submitted address. */
    @FunctionalInterface
    private interface Link {
        Optional<String> issue() throws SQLException;
    }

    /**
     * The email submitted for a password reset link.
     *
     * @param email account email address
     */
    private record ResetRequest(String email) {}
    /**
     * The reset token and replacement password submitted by the user.
     *
     * @param token password reset token
     * @param password replacement password
     */
    private record Reset(String token, char[] password) {}
    /**
     * The token submitted to verify an email address.
     *
     * @param token email verification token
     */
    private record Verification(String token) {}

    /**
     * The submitted sign-in or registration credentials.
     *
     * @param email account email address
     * @param password submitted password
     */
    private record Credentials(String email, char[] password) {}
}
