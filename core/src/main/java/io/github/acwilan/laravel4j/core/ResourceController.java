package io.github.acwilan.laravel4j.core;

/** Handles the conventional actions registered by {@link Router#resource}. */
public interface ResourceController {
    /** Handles a request to list resources. */
    Response index(Request request) throws Exception;

    /** Handles a request to show the resource creation form. */
    Response create(Request request) throws Exception;

    /** Handles a request to create a resource. */
    Response store(Request request) throws Exception;

    /** Handles a request to show a resource. */
    Response show(Request request) throws Exception;

    /** Handles a request to show the resource editing form. */
    Response edit(Request request) throws Exception;

    /** Handles a request to update a resource. */
    Response update(Request request) throws Exception;

    /** Handles a request to delete a resource. */
    Response destroy(Request request) throws Exception;
}
