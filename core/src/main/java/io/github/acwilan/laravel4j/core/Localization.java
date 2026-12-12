package io.github.acwilan.laravel4j.core;

import com.ibm.icu.text.MessageFormat;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Selects a request locale and formats messages from an application resource bundle. */
public final class Localization {
    private static final ScopedValue<Selection> CURRENT = ScopedValue.newInstance();
    private static final ResourceBundle.Control CANDIDATES =
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);
    private final String baseName;
    private final ClassLoader loader;
    private final Locale fallback;
    private final List<Locale> supported;
    private final ConcurrentMap<Locale, Optional<ResourceBundle>> bundles = new ConcurrentHashMap<>();

    /**
     * Configures a UTF-8 properties catalog and the locales used for negotiation.
     *
     * @param baseName the resource bundle base name
     * @param loader the class loader for the catalog files
     * @param fallback the locale used when no supported locale matches, also included among supported locales
     * @param supported the supported locales in lookup order
     */
    public Localization(String baseName, ClassLoader loader, Locale fallback, List<Locale> supported) {
        this.baseName = Objects.requireNonNull(baseName);
        this.loader = Objects.requireNonNull(loader);
        this.fallback = Objects.requireNonNull(fallback);
        var locales = new LinkedHashSet<>(List.copyOf(supported));
        locales.add(fallback);
        this.supported = List.copyOf(locales);
    }

    /**
     * Negotiates a supported locale using Accept-Language, falling back when the header is absent, invalid, or unmatched.
     *
     * @return middleware that binds the locale for the delegated request handling
     */
    public Middleware middleware() {
        return middleware(request -> null);
    }

    /**
     * Binds a locale while downstream middleware and the handler run. An exact
     * supported preference takes precedence over Accept-Language negotiation.
     * The prior locale binding is restored when delegation returns or throws.
     *
     * @param preference the function returning an application preference, or null when none is available
     * @return middleware that binds the selected locale and catalog for downstream code
     */
    public Middleware middleware(Function<Request, Locale> preference) {
        Objects.requireNonNull(preference);
        return (request, next) -> {
            Locale selected = preference.apply(request);
            if (selected == null || !supported.contains(selected)) {
                selected = negotiate(request.header("Accept-Language").orElse(""));
            }
            return ScopedValue.where(CURRENT, new Selection(this, selected)).call(() -> next.handle(request));
        };
    }

    /**
     * Returns the locale active in the current scope.
     *
     * @return the bound request locale, or the JVM default if no request locale is bound
     */
    public static Locale locale() {
        return CURRENT.isBound() ? CURRENT.get().locale() : Locale.getDefault();
    }

    /**
     * Formats a UTF-8 catalog entry with named ICU arguments. Lookup tries
     * the selected locale and its parents, then the configured fallback and
     * its parents, then the base catalog. Without a bound locale, lookup starts
     * with the configured fallback.
     *
     * @param key the catalog entry name
     * @param arguments the values for named placeholders
     * @return the formatted message, or the key if no entry exists
     * @throws UncheckedIOException if the catalog cannot be read
     * @throws IllegalArgumentException if the message pattern or arguments are invalid
     */
    public String translate(String key, Map<String, ?> arguments) {
        Locale requested = CURRENT.isBound() ? locale() : fallback;
        var translation = find(key, requested);
        return translation == null ? key : new MessageFormat(translation.pattern(), translation.locale()).format(arguments);
    }

    static String validationMessage(String key) {
        if (!CURRENT.isBound()) {
            return null;
        }
        var selection = CURRENT.get();
        var translation = selection.catalog().find(key, selection.locale());
        return translation == null ? null : translation.pattern();
    }

    private Locale negotiate(String header) {
        try {
            var ranges = Locale.LanguageRange.parse(header).stream().filter(range -> range.getWeight() > 0).toList();
            return Objects.requireNonNullElse(Locale.lookup(ranges, supported), fallback);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    private Translation find(String key, Locale requested) {
        var candidates = new LinkedHashSet<>(CANDIDATES.getCandidateLocales(baseName, requested));
        candidates.remove(Locale.ROOT);
        candidates.addAll(CANDIDATES.getCandidateLocales(baseName, fallback));
        for (Locale candidate : candidates) {
            var bundle = bundles.computeIfAbsent(candidate, this::loadBundle);
            if (bundle.isPresent() && bundle.get().containsKey(key)) {
                return new Translation(bundle.get().getString(key), candidate.equals(Locale.ROOT) ? fallback : candidate);
            }
        }
        return null;
    }

    private Optional<ResourceBundle> loadBundle(Locale locale) {
        String resource = CANDIDATES.toResourceName(CANDIDATES.toBundleName(baseName, locale), "properties");
        try (var stream = loader.getResourceAsStream(resource)) {
            if (stream == null) {
                return Optional.empty();
            }
            return Optional.of(new PropertyResourceBundle(new InputStreamReader(stream, UTF_8)));
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not read catalog " + resource, exception);
        }
    }

    /**
     * The catalog and locale bound to downstream request handling.
     */
    private record Selection(Localization catalog, Locale locale) {
    }

    /** A resolved translation and its locale. */
    private record Translation(String pattern, Locale locale) {
    }
}
