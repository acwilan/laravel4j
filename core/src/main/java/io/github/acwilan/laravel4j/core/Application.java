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

public final class Application implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(Application.class.getName());
    private final Server server;
    private final ServerConnector connector;
    private final List<ServiceProvider> providers;
    private boolean closed;

    private Application(Server server, ServerConnector connector, List<ServiceProvider> providers) {
        this.server = server;
        this.connector = connector;
        this.providers = providers;
    }

    public static Application start(String host, int port, Router router) throws Exception {
        return start(host, port, router, SessionStore.inMemory());
    }

    public static Application start(String host, int port, Router router, SessionStore store) throws Exception {
        return start(host, port, router, List.of(), store);
    }

    /** Registers every provider, then boots every provider, in list order. */
    public static Application start(String host, int port, List<? extends ServiceProvider> providers) throws Exception {
        return start(host, port, providers, SessionStore.inMemory());
    }

    public static Application start(String host, int port, List<? extends ServiceProvider> providers, SessionStore store)
            throws Exception {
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
            return start(host, port, router, configured, store);
        } catch (Exception | Error failure) {
            closeProviders(registered, failure);
            throw failure;
        }
    }

    private static Application start(String host, int port, Router router, List<ServiceProvider> providers, SessionStore store)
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
        context.addServlet(new ServletHolder(new DispatchServlet(router.dispatcher())), "/*");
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

    public int port() {
        return connector.getLocalPort();
    }

    public void join() throws InterruptedException {
        server.join();
    }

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

    private static final class DispatchServlet extends HttpServlet {
        private final Router.Dispatch dispatcher;

        private DispatchServlet(Router.Dispatch dispatcher) {
            this.dispatcher = dispatcher;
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
                LOG.log(System.Logger.Level.ERROR,
                        "Unhandled exception for " + request.getMethod() + " " + request.getRequestURI(), exception);
                response = Response.text(500, "Internal Server Error");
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
