package io.github.acwilan.laravel4j.core;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ValidatorFactory;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class Validation implements AutoCloseable {
    private final ValidatorFactory factory = jakarta.validation.Validation.byDefaultProvider()
            .configure()
            .messageInterpolator(new ParameterMessageInterpolator())
            .buildValidatorFactory();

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

    private <T> Stream<ConstraintViolation<T>> violations(T input) {
        return factory.getValidator().validate(input).stream()
                .sorted(Comparator.comparing(ConstraintViolation<T>::getMessage));
    }

    static final class Failed extends RuntimeException {
        private final Map<String, List<String>> errors;

        private Failed(Map<String, List<String>> errors) {
            super("The given data was invalid.");
            this.errors = errors;
        }

        Response response() {
            return Response.json(422, Map.of("message", getMessage(), "errors", errors));
        }
    }

    @Override
    public void close() {
        factory.close();
    }
}
