package io.github.acwilan.laravel4j.inertia;

import freemarker.cache.ClassTemplateLoader;
import freemarker.core.HTMLOutputFormat;
import freemarker.template.Configuration;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;
import freemarker.template.TemplateMethodModelEx;
import freemarker.template.TemplateModelException;
import freemarker.template.TemplateScalarModel;
import io.github.acwilan.laravel4j.core.Response;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Renders UTF-8 FreeMarker templates as HTML with automatic escaping.
 * Use this for routes that render standalone HTML with a template and model.
 * For Inertia page responses, use {@link Inertia}.
 */
public final class Views {
    private final Configuration templates;

    /**
     * Configures a renderer for templates under the given classpath root.
     *
     * @param resources the class loader that provides the templates
     * @param templateRoot the classpath directory containing the templates
     */
    public Views(ClassLoader resources, String templateRoot) {
        templates = new Configuration(Configuration.VERSION_2_3_35);
        templates.setTemplateLoader(new ClassTemplateLoader(resources, templateRoot));
        templates.setDefaultEncoding(StandardCharsets.UTF_8.name());
        templates.setLocalizedLookup(false);
        templates.setOutputFormat(HTMLOutputFormat.INSTANCE);
        templates.setAutoEscapingPolicy(Configuration.FORCE_AUTO_ESCAPING_POLICY);
        templates.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        templates.setLogTemplateExceptions(false);
        templates.setWrapUncheckedExceptions(true);
    }

    /**
     * Configures a renderer with a {@code viteAsset(source)} function available in
     * templates. The function resolves one manifest key using {@link ViteAssets#url(String)}.
     *
     * @param resources the class loader that provides the templates
     * @param templateRoot the classpath directory containing the templates
     * @param assets the loaded Vite manifest used to resolve asset URLs
     */
    public Views(ClassLoader resources, String templateRoot, ViteAssets assets) {
        this(resources, templateRoot);
        templates.setSharedVariable("viteAsset", (TemplateMethodModelEx) arguments -> {
            if (arguments.size() != 1 || !(arguments.get(0) instanceof TemplateScalarModel source)) {
                throw new TemplateModelException("viteAsset expects a single Vite manifest key");
            }
            try {
                return assets.url(source.getAsString());
            } catch (IOException exception) {
                throw new TemplateModelException(exception.getMessage(), exception);
            }
        });
    }

    /**
     * Renders the named template with its model as a 200 HTML response with
     * {@code X-Content-Type-Options: nosniff}.
     *
     * @param template the template name relative to the configured root
     * @param model the values exposed to the template by name
     * @return the rendered HTML response
     * @throws IOException if the template cannot be loaded or read
     * @throws TemplateException if processing the template fails
     */
    public Response render(String template, Map<String, ?> model) throws IOException, TemplateException {
        var html = new StringWriter();
        templates.getTemplate(template).process(model, html);
        return Response.html(200, html.toString()).withHeader("X-Content-Type-Options", "nosniff");
    }
}
