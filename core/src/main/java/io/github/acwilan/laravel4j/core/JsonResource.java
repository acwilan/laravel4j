package io.github.acwilan.laravel4j.core;

import java.util.List;

/**
 * Maps a source object to the DTO exposed by a JSON API.
 */
@FunctionalInterface
public interface JsonResource<T, D> {
    D toDto(T source);

    default Response response(int status, T source) {
        return Response.json(status, new ResourceData<>(toDto(source)));
    }

    default Response collection(int status, List<? extends T> sources) {
        return Response.json(status, new ResourceData<>(sources.stream().map(this::toDto).toList()));
    }

    default Response page(int status, List<? extends T> sources, int page, int perPage, boolean hasNext) {
        if (page < 1 || perPage < 1) {
            throw new IllegalArgumentException("Page and perPage must be positive");
        }
        return Response.json(status, new ResourcePage<>(
                sources.stream().map(this::toDto).toList(), new ResourcePageMeta(page, perPage, hasNext)));
    }
}

record ResourceData<D>(D data) {}

record ResourcePage<D>(List<D> data, ResourcePageMeta meta) {}

record ResourcePageMeta(int page, int perPage, boolean hasNext) {}
