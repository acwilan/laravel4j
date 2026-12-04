package io.github.acwilan.laravel4j.core;

/** Handles the conventional actions registered by {@link Router#resource}. */
public interface ResourceController {
    Response index(Request request) throws Exception;

    Response create(Request request) throws Exception;

    Response store(Request request) throws Exception;

    Response show(Request request) throws Exception;

    Response edit(Request request) throws Exception;

    Response update(Request request) throws Exception;

    Response destroy(Request request) throws Exception;
}
