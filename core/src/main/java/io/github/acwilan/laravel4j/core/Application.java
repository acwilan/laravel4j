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
import java.util.Objects;
import java.util.Set;

public final class Application implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(Application.class.getName());
    private final Server server;
    private final ServerConnector connector;

    private Application(Server server, ServerConnector connector) {
        this.server = server;
        this.connector = connector;
    }

    public static Application start(String host, int port, Router router) throws Exception {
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
        sessions.setSessionTrackingModes(Set.of(SessionTrackingMode.COOKIE));
        sessions.setHttpOnly(true);
        sessions.setSameSite(HttpCookie.SameSite.LAX);
        sessions.setMaxInactiveInterval(30 * 60);
        context.addServlet(new ServletHolder(new DispatchServlet(router.dispatcher())), "/*");
        server.setHandler(context);

        try {
            server.start();
            return new Application(server, connector);
        } catch (Exception exception) {
            try {
                server.stop();
            } catch (Exception stopFailure) {
                exception.addSuppressed(stopFailure);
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
    public void close() throws Exception {
        server.stop();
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
                response = Objects.requireNonNull(dispatcher.handle(request), "Handler returned null");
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
