package io.github.acwilan.laravel4j.core;

/**
 * Handles the conventional actions registered by {@link Router#resource}.
 * Member actions can read the configured resource parameter using
 * {@link Request#pathParam(String)}.
 */
public interface ResourceController {
    /**
     * Lists the resources.
     *
     * @param request the matched collection route request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response index(Request request) throws Exception;

    /**
     * Shows the creation form.
     *
     * @param request the matched collection route request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response create(Request request) throws Exception;

    /**
     * Creates a resource from the request.
     *
     * @param request the matched collection route request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response store(Request request) throws Exception;

    /**
     * Shows a resource.
     *
     * @param request the matched member request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response show(Request request) throws Exception;

    /**
     * Shows the editing form for a resource.
     *
     * @param request the matched member request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response edit(Request request) throws Exception;

    /**
     * Updates a resource.
     *
     * @param request the matched member request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response update(Request request) throws Exception;

    /**
     * Deletes a resource.
     *
     * @param request the matched member request
     * @return the non-null response to send
     * @throws Exception if the action fails
     */
    Response destroy(Request request) throws Exception;
}
