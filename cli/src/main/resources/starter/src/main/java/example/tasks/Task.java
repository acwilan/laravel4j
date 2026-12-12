package example.tasks;

import java.util.UUID;

/**
 * A task’s identifier, title and completion state.
 *
 * @param id task identifier
 * @param title task title
 * @param completed whether the task is complete
 */
record Task(UUID id, String title, boolean completed) {
}
