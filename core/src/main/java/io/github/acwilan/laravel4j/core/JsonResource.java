package io.github.acwilan.laravel4j.core;

import java.util.List;

/**
 * Maps domain values to the DTOs exposed by a JSON API.
 *
 * @param <T> the domain value type
 * @param <D> the serialized DTO type
 */
@FunctionalInterface
public interface JsonResource<T, D> {
    /**
     * Maps a domain value to its serialized representation.
     *
     * @param source the domain value
     * @return the DTO to serialize
     */
    D toDto(T source);

    /**
     * Wraps a mapped value under the JSON property {@code data}.
     *
     * @param status the HTTP response status
     * @param source the domain value
     * @return the JSON response
     * @throws IllegalArgumentException if the result cannot be serialized
     */
    default Response response(int status, T source) {
        return Response.json(status, new ResourceData<>(toDto(source)));
    }

    /**
     * Wraps mapped values under {@code data}, preserving their input order.
     *
     * @param status the HTTP response status
     * @param sources the domain values to map in list order
     * @return the JSON response
     * @throws IllegalArgumentException if the result cannot be serialized
     */
    default Response collection(int status, List<? extends T> sources) {
        return Response.json(status, new ResourceData<>(sources.stream().map(this::toDto).toList()));
    }

    /**
     * Wraps mapped values under {@code data} in input order and includes pagination details under {@code meta}.
     *
     * @param status the HTTP response status
     * @param sources the domain values to map in list order
     * @param page the one-based page number
     * @param perPage the positive page size
     * @param hasNext whether there is another page
     * @return the JSON response
     * @throws IllegalArgumentException if page or perPage is not positive, or the result cannot be serialized
     */
    default Response page(int status, List<? extends T> sources, int page, int perPage, boolean hasNext) {
        if (page < 1 || perPage < 1) {
            throw new IllegalArgumentException("Page and perPage must be positive");
        }
        return Response.json(status, new ResourcePage<>(
                sources.stream().map(this::toDto).toList(), new ResourcePageMeta(page, perPage, hasNext)));
    }
}

/**
 * The JSON envelope for resource data.
 *
 * @param <D> the data type
 * @param data the mapped value or collection
 */
record ResourceData<D>(D data) {}

/**
 * A resource collection with pagination metadata.
 *
 * @param <D> the DTO type
 * @param data the mapped values in input order
 * @param meta the pagination metadata
 */
record ResourcePage<D>(List<D> data, ResourcePageMeta meta) {}

/**
 * Metadata describing the current resource page.
 *
 * @param page the one-based page number
 * @param perPage the requested page size
 * @param hasNext whether another page is available
 */
record ResourcePageMeta(int page, int perPage, boolean hasNext) {}
