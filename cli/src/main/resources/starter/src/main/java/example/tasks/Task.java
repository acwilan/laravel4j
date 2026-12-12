package example.tasks;

import java.util.UUID;

/** A task’s identifier, title and completion state. */
record Task(UUID id, String title, boolean completed) {
}
