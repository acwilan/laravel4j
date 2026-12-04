package example.tasks;

import java.util.UUID;

record Task(UUID id, String title, boolean completed) {
}
