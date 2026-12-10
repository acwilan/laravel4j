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

public final class Views {
    private final Configuration templates;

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

    public Response render(String template, Map<String, ?> model) throws IOException, TemplateException {
        var html = new StringWriter();
        templates.getTemplate(template).process(model, html);
        return Response.html(200, html.toString()).withHeader("X-Content-Type-Options", "nosniff");
    }
}
