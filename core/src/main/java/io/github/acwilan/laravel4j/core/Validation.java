package io.github.acwilan.laravel4j.core;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ValidatorFactory;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Validation implements AutoCloseable {
    private final ValidatorFactory factory = jakarta.validation.Validation.byDefaultProvider()
            .configure()
            .messageInterpolator(new ParameterMessageInterpolator())
            .buildValidatorFactory();

    public <T> Map<String, String> errors(T input) {
        Map<String, String> errors = new LinkedHashMap<>();
        factory.getValidator().validate(input).stream()
                .sorted(Comparator.comparing(ConstraintViolation<T>::getMessage))
                .forEach(violation -> errors.putIfAbsent(
                        violation.getPropertyPath().toString(), violation.getMessage()));
        return Map.copyOf(errors);
    }

    @Override
    public void close() {
        factory.close();
    }
}
