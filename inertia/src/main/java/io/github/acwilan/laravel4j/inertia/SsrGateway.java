package io.github.acwilan.laravel4j.inertia;

import io.github.acwilan.laravel4j.core.OutboundHttpClient;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Posts an Inertia page to a trusted server-side renderer with a two-second
 * timeout. Failed or invalid responses leave the adapter free to render its
 * client-side shell.
 */
final class SsrGateway {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final System.Logger LOG = System.getLogger(SsrGateway.class.getName());

    private final String target;
    private final OutboundHttpClient client;

    SsrGateway(URI endpoint) {
        if (endpoint.getHost() == null || endpoint.getRawFragment() != null
                || endpoint.getRawPath().startsWith("//")) {
            throw new IllegalArgumentException("Expected an HTTP(S) Inertia SSR endpoint");
        }
        URI origin = endpoint.resolve("/");
        String path = endpoint.getRawPath();
        String query = endpoint.getRawQuery();
        this.target = (path.isEmpty() ? "/" : path) + (query == null ? "" : "?" + query);
        this.client = OutboundHttpClient.builder(origin)
                .connectTimeout(TIMEOUT)
                .timeout(TIMEOUT)
                .build();
    }

    Optional<Rendered> render(Map<String, Object> page) {
        try {
            var response = client.sendJson(OutboundHttpClient.Method.POST, target, page);
            if (response.status() == 200) {
                var rendered = response.json(Rendered.class);
                if (rendered != null && rendered.body() != null && !rendered.body().isBlank()
                        && rendered.head() != null && rendered.head().stream().allMatch(String.class::isInstance)) {
                    return Optional.of(rendered);
                }
            }
            LOG.log(System.Logger.Level.WARNING, "Inertia SSR returned an invalid render (HTTP {0})",
                    response.status());
        } catch (IOException exception) {
            LOG.log(System.Logger.Level.WARNING, "Inertia SSR request failed ({0})",
                    exception.getClass().getSimpleName());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }

    /**
     * The markup returned by the server-side renderer for insertion into the document.
     *
     * @param head the markup snippets for the document head
     * @param body the nonblank markup for the document body
     */
    record Rendered(List<String> head, String body) {
    }
}
