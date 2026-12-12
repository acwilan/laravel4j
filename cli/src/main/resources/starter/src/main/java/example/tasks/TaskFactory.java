package example.tasks;

import org.jooq.DSLContext;
import org.jooq.InsertValuesStep4;
import org.jooq.Record;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * Builds an owned task fixture with configurable values.
 *
 * @param id task identifier
 * @param ownerId identifier of an existing account
 * @param title task title
 * @param isCompleted initial completion state
 * @param createdAt creation timestamp, or {@code null} to omit the creation record
 */
record TaskFactory(UUID id, long ownerId, String title, boolean isCompleted, OffsetDateTime createdAt) {
    static TaskFactory forOwner(long ownerId, String title) {
        return new TaskFactory(UUID.randomUUID(), ownerId, title, false, null);
    }

    TaskFactory withId(UUID id) {
        return new TaskFactory(id, ownerId, title, isCompleted, createdAt);
    }

    TaskFactory completed() {
        return new TaskFactory(id, ownerId, title, true, createdAt);
    }

    TaskFactory createdAt(OffsetDateTime timestamp) {
        return new TaskFactory(id, ownerId, title, isCompleted, timestamp);
    }

    void create(DSLContext transaction) {
        insertTask(transaction).execute();
        recordCreation(transaction);
    }

    void createIfMissing(DSLContext transaction) {
        if (insertTask(transaction).onConflict(field(name("id"))).doNothing().execute() == 1) {
            recordCreation(transaction);
        }
    }

    private InsertValuesStep4<Record, UUID, Long, String, Boolean> insertTask(DSLContext transaction) {
        return transaction.insertInto(table(name("tasks")),
                        field(name("id"), UUID.class), field(name("owner_id"), Long.class),
                        field(name("title"), String.class), field(name("completed"), Boolean.class))
                .values(id, ownerId, title, isCompleted);
    }

    private void recordCreation(DSLContext transaction) {
        if (createdAt != null) {
            transaction.insertInto(table(name("task_creations")),
                            field(name("task_id"), UUID.class), field(name("created_at"), OffsetDateTime.class))
                    .values(id, createdAt).execute();
        }
    }
}
