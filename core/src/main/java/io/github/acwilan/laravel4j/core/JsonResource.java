package io.github.acwilan.laravel4j.core;

import java.util.List;

/**
 * Maps a source object to the DTO exposed by a JSON API.
 */
@FunctionalInterface
public interface JsonResource<T, D> {
    /** Maps a domain value to its serialized representation. */
    D toDto(T source);

    /** Wraps a mapped value in a JSON response. */
    default Response response(int status, T source) {
        return Response.json(status, new ResourceData<>(toDto(source)));
    }

    /** Maps and wraps a collection in a JSON response. */
    default Response collection(int status, List<? extends T> sources) {
        return Response.json(status, new ResourceData<>(sources.stream().map(this::toDto).toList()));
    }

    /** Maps a page and includes pagination metadata in the JSON response. */
    default Response page(int status, List<? extends T> sources, int page, int perPage, boolean hasNext) {
        if (page < 1 || perPage < 1) {
            throw new IllegalArgumentException("Page and perPage must be positive");
        }
        return Response.json(status, new ResourcePage<>(
                sources.stream().map(this::toDto).toList(), new ResourcePageMeta(page, perPage, hasNext)));
    }
}

/** The JSON envelope for resource data. */
record ResourceData<D>(D data) {}

/** A resource collection with pagination metadata. */
record ResourcePage<D>(List<D> data, ResourcePageMeta meta) {}

/** Metadata describing the current resource page. */
record ResourcePageMeta(int page, int perPage, boolean hasNext) {}
