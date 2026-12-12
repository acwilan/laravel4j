package example.tasks;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Validated fields submitted when creating or updating a task.
 *
 * @param title task title, stripped of leading and trailing whitespace before validation
 * @param completed requested completion state
 */
record TaskInput(
        @NotBlank(message = "Enter a title.")
        @Size(max = 200, message = "Use 200 characters or fewer.") String title,
        @NotNull(message = "Choose a completion status.") Boolean completed
) {
    TaskInput {
        title = title == null ? null : title.strip();
    }
}
