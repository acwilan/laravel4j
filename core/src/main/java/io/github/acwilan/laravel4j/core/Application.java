package io.github.acwilan.laravel4j.core;

import jakarta.servlet.SessionTrackingMode;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.eclipse.jetty.util.thread.VirtualThreadPool;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Runs an embedded Jetty HTTP server with virtual-thread request handling.
 * Configure routes before startup, when the server takes a dispatch snapshot.
 * The caller owns the returned application and should close it when finished.
 * <p>Provider-based startup registers all providers, then boots them in the
 * same order before accepting traffic. Shutdown stops the server before closing
 * providers in reverse order.
 *
 * @see ServiceProvider
 * @see Router
 */
public final class Application implements AutoCloseable {
    private final Server server;
    private final ServerConnector connector;
    private final List<ServiceProvider> providers;
    private boolean closed;

    private Application(Server server, ServerConnector connector, List<ServiceProvider> providers) {
        this.server = server;
        this.connector = connector;
        this.providers = providers;
    }

    /**
     * Starts the server with an in-memory session store and {@linkplain ErrorHandling#defaults() default error handling}.
     *
     * @param host the address to bind
     * @param port the port to bind, or zero to select an available port
     * @param router the configured routes
     * @return the running application
     * @throws Exception if server startup fails
     */
    public static Application start(String host, int port, Router router) throws Exception {
        return start(host, port, router, SessionStore.inMemory());
    }

    /**
     * Starts the server with the supplied session store and default error handling.
     *
     * @param host the address to bind
     * @param port the port to bind, or zero to select an available port
     * @param router the configured routes
     * @param store the session storage configuration
     * @return the running application
     * @throws Exception if server startup fails
     */
    public static Application start(String host, int port, Router router, SessionStore store) throws Exception {
        return start(host, port, router, store, ErrorHandling.defaults());
    }

    /**
     * Starts the server with the supplied session store and error handling.
     *
     * @param host the address to bind
     * @param port the port to bind, or zero to select an available port
     * @param router the configured routes
     * @param store the session storage configuration
     * @param errors the policy for unexpected request exceptions
     * @return the running application
     * @throws Exception if server startup fails
     */
    public static Application start(String host, int port, Router router, SessionStore store, ErrorHandling errors)
            throws Exception {
        return start(host, port, router, List.of(), store, errors);
    }

    /**
     * Starts the server with an in-memory session store and {@linkplain ErrorHandling#defaults() default error handling}.
     *
     * @param host the address to bind
     * @param port the port to bind, or zero to select an available port
     * @param providers the providers in registration and boot order
     * @return the running application
     * @throws Exception if provider setup or server startup fails
     */
    public static Application start(String host, int port, List<? extends ServiceProvider> providers) throws Exception {
        return start(host, port, providers, SessionStore.inMemory());
    }

    /**
     * Starts the server with the supplied session store and default error handling.
     *
     * @param host the address to bind
     * @param port the port to bind, or zero to select an available port
     * @param providers the providers in registration and boot order
     * @param store the session storage configuration
     * @return the running application
     * @throws Exception if provider setup or server startup fails
     */
    public static Application start(String host, int port, List<? extends ServiceProvider> providers, SessionStore store)
            throws Exception {
        return start(host, port, providers, store, ErrorHandling.defaults());
    }

    /**
     * Starts the server with the supplied session store and error handling.
     * If startup fails, providers whose registration began are closed in reverse
     * order. Cleanup failures are suppressed on the original failure.
     *
     * @param host the address to bind
     * @param port the port to bind, or zero to select an available port
     * @param providers the providers in registration and boot order
     * @param store the session storage configuration
     * @param errors the policy for unexpected request exceptions
     * @return the running application
     * @throws Exception if provider setup or server startup fails
     */
    public static Application start(String host, int port, List<? extends ServiceProvider> providers, SessionStore store,
                                    ErrorHandling errors) throws Exception {
        List<ServiceProvider> configured = List.copyOf(providers);
        List<ServiceProvider> registered = new ArrayList<>();
        try {
            for (ServiceProvider provider : configured) {
                registered.add(provider);
                provider.register();
            }

            var router = new Router();
            for (ServiceProvider provider : configured) {
                provider.boot(router);
            }
            return start(host, port, router, configured, store, errors);
        } catch (Exception | Error failure) {
            closeProviders(registered, failure);
            throw failure;
        }
    }

    /**
     * Returns the bound HTTP port.
     *
     * @return the actual port, including a port selected automatically at startup
     */
    public int port() {
        return connector.getLocalPort();
    }

    /**
     * Waits for the server to stop.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public void join() throws InterruptedException {
        server.join();
    }

    /**
     * Stops the server and closes the providers in reverse registration order.
     * Every provider is given a chance to close even if stopping the server or
     * closing another provider fails. Subsequent calls have no effect.
     *
     * @throws Exception if shutdown fails, with later failures suppressed on the first
     */
    @Override
    public synchronized void close() throws Exception {
        if (closed) {
            return;
        }
        closed = true;

        Throwable failure = null;
        try {
            server.stop();
        } catch (Exception | Error stopFailure) {
            failure = stopFailure;
        }
        failure = closeProviders(providers, failure);
        if (failure instanceof Exception exception) {
            throw exception;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

    private static Application start(String host, int port, Router router, List<ServiceProvider> providers,
                                     SessionStore store, ErrorHandling errors)
            throws Exception {
        var threads = new QueuedThreadPool();
        threads.setVirtualThreadsExecutor(new VirtualThreadPool());
        var server = new Server(threads);
        server.setStopTimeout(5_000);

        var connector = new ServerConnector(server);
        connector.setHost(host);
        connector.setPort(port);
        server.addConnector(connector);

        var context = new ServletContextHandler("/", ServletContextHandler.SESSIONS);
        var sessions = context.getSessionHandler();
        store.configure(sessions);
        sessions.setSessionTrackingModes(Set.of(SessionTrackingMode.COOKIE));
        sessions.setHttpOnly(true);
        sessions.setSameSite(HttpCookie.SameSite.LAX);
        sessions.setMaxInactiveInterval(30 * 60);
        context.addServlet(new ServletHolder(new DispatchServlet(router.dispatcher(), errors)), "/*");
        if (router.broadcasting() != null) {
            router.broadcasting().configure(context);
        }
        server.setHandler(context);

        try {
            server.start();
            return new Application(server, connector, providers);
        } catch (Exception | Error exception) {
            try {
                server.stop();
            } catch (Exception | Error stopFailure) {
                if (exception != stopFailure) {
                    exception.addSuppressed(stopFailure);
                }
            }
            throw exception;
        }
    }

    private static Throwable closeProviders(List<ServiceProvider> providers, Throwable failure) {
        for (ServiceProvider provider : providers.reversed()) {
            try {
                provider.close();
            } catch (Exception | Error closeFailure) {
                if (failure == null) {
                    failure = closeFailure;
                } else if (failure != closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
        }
        return failure;
    }

    /**
     * Adapts servlet requests to the router and writes the returned response.
     * Each dispatch starts with an empty {@link ExecutionContext}. Expected HTTP
     * and validation failures become responses directly, and unexpected exceptions
     * are delegated to {@link ErrorHandling}.
     */
    private static final class DispatchServlet extends HttpServlet {
        private final Router.Dispatch dispatcher;

        private final ErrorHandling errors;

        private DispatchServlet(Router.Dispatch dispatcher, ErrorHandling errors) {
            this.dispatcher = dispatcher;
            this.errors = Objects.requireNonNull(errors);
        }

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse servletResponse) throws IOException {
            Response response;
            try {
                response = ExecutionContext.empty().call(
                        () -> Objects.requireNonNull(dispatcher.handle(request), "Handler returned null"));
            } catch (Validation.Failed exception) {
                response = exception.response();
            } catch (HttpException exception) {
                response = Response.text(exception.status(), exception.getMessage());
            } catch (Exception exception) {
                response = errors.handleUnexpected(request.getMethod(), exception);
            }

            servletResponse.setStatus(response.status());
            response.headers().forEach(servletResponse::setHeader);
            if (response.status() == 413 && request.getProtocol().startsWith("HTTP/1.")) {
                // The rejected request can still have unread body bytes.
                servletResponse.setHeader("Connection", "close");
            }
            if (response.status() >= 200 && response.status() != 204 && response.status() != 304) {
                byte[] body = response.body();
                servletResponse.setContentLength(body.length);
                if (!request.getMethod().equals("HEAD") && body.length > 0) {
                    servletResponse.getOutputStream().write(body);
                }
            }
        }
    }
}
