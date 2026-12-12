package io.github.acwilan.laravel4j.core;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ValidatorFactory;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** Validates input objects and builds field-level error messages. */
public final class Validation implements AutoCloseable {
    private final ValidatorFactory factory = jakarta.validation.Validation.byDefaultProvider()
            .configure()
            .messageInterpolator(new LocalizedMessages())
            .buildValidatorFactory();

    /** Returns validation errors for an input object. */
    public <T> Map<String, String> errors(T input) {
        Map<String, String> errors = new LinkedHashMap<>();
        violations(input)
                .forEach(violation -> errors.putIfAbsent(
                        violation.getPropertyPath().toString(), violation.getMessage()));
        return Map.copyOf(errors);
    }

    /** Returns valid input or stops request handling with a JSON 422 response. */
    public <T> T validate(T input) {
        Map<String, List<String>> errors = new LinkedHashMap<>();
        violations(input).forEach(violation -> errors
                .computeIfAbsent(violation.getPropertyPath().toString(), field -> new ArrayList<>())
                .add(violation.getMessage()));
        if (!errors.isEmpty()) {
            throw new Failed(errors);
        }
        return input;
    }

    /** Releases the underlying validator resources. */
    @Override
    public void close() {
        factory.close();
    }

    private <T> Stream<ConstraintViolation<T>> violations(T input) {
        return factory.getValidator().validate(input).stream()
                .sorted(Comparator.comparing(ConstraintViolation<T>::getMessage));
    }

    /** Selects localized messages for validation failures. */
    private static final class LocalizedMessages extends ParameterMessageInterpolator {
        @Override
        public String interpolate(String template, Context context) {
            return interpolate(template, context, Localization.locale());
        }

        @Override
        public String interpolate(String template, Context context, Locale locale) {
            if (template.startsWith("{") && template.indexOf('}', 1) == template.length() - 1) {
                String translated = Localization.validationMessage(template.substring(1, template.length() - 1));
                if (translated != null) {
                    template = translated;
                }
            }
            return super.interpolate(template, context, locale);
        }
    }

    /** Carries a failed validation result. */
    static final class Failed extends RuntimeException {
        private final Map<String, List<String>> errors;

        private Failed(Map<String, List<String>> errors) {
            super(Objects.requireNonNullElse(Localization.validationMessage("validation.invalid"),
                    "The given data was invalid."));
            this.errors = errors;
        }

        Response response() {
            return Response.json(422, Map.of("message", getMessage(), "errors", errors));
        }
    }
}
