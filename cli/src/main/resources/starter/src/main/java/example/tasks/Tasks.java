package example.tasks;

import io.github.acwilan.laravel4j.database.Database;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persists and retrieves tasks for the Tasks application. */
final class Tasks {
    static final int PAGE_SIZE = 20;

    private static final Table<Record> TABLE = DSL.table(DSL.name("tasks"));
    private static final Table<Record> CREATIONS = DSL.table(DSL.name("task_creations"));
    private static final Field<UUID> TASK_ID = DSL.field(DSL.name("task_id"), UUID.class);
    private static final Field<String> CREATED_AT = DSL.field(DSL.name("created_at"), OffsetDateTime.class)
            .convertFrom(String.class, timestamp -> timestamp == null ? null : timestamp.toInstant().toString());
    private static final Field<UUID> ID = DSL.field(DSL.name("id"), UUID.class);
    private static final Field<String> TITLE = DSL.field(DSL.name("title"), String.class);
    private static final Field<Boolean> COMPLETED = DSL.field(DSL.name("completed"), Boolean.class);

    private static final Field<Long> OWNER_ID = DSL.field(DSL.name("owner_id"), Long.class);

    /**
     * A task paired with its owning account.
     *
     * @param task stored task
     * @param ownerId account identifier, or {@code null} for an unassigned legacy task
     */
    record OwnedTask(Task task, Long ownerId) {}
    /**
     * The task fields needed for a list response.
     *
     * @param id task identifier
     * @param title task title
     * @param completed whether the task is complete
     * @param createdAt ISO-8601 creation instant, or {@code null} when no creation record exists
     */
    record ListedTask(UUID id, String title, boolean completed, String createdAt) {}
    /**
     * A page of tasks and its navigation state.
     *
     * @param tasks tasks on this page
     * @param number one-based page number
     * @param hasNext whether a following page exists
     */
    record Page(List<ListedTask> tasks, int number, boolean hasNext) {}

    private final Database database;
    private final DSLContext sql;

    Tasks(Database database) {
        this.database = database;
        this.sql = database.sql();
    }

    List<Task> forOwner(long ownerId) {
        return sql.select(ID, TITLE, COMPLETED).from(TABLE).where(ownedBy(ownerId))
                .orderBy(TITLE.asc(), ID.asc()).fetch(Tasks::task);
    }

    Page pageForOwner(long ownerId, int page) {
        if (page < 1) {
            throw new IllegalArgumentException("Page must be positive");
        }
        var rows = sql.select(ID, TITLE, COMPLETED, CREATED_AT)
                .from(TABLE.leftJoin(CREATIONS).on(ID.eq(TASK_ID)))
                .where(ownedBy(ownerId))
                .orderBy(TITLE.asc(), ID.asc())
                .limit(PAGE_SIZE + 1).offset((page - 1L) * PAGE_SIZE)
                .fetch(row -> listedTask(task(row), row.get(CREATED_AT)));
        boolean hasNext = rows.size() > PAGE_SIZE;
        return new Page(List.copyOf(rows.subList(0, Math.min(rows.size(), PAGE_SIZE))), page, hasNext);
    }

    int countForOwner(long ownerId) {
        return sql.fetchCount(TABLE, ownedBy(ownerId));
    }

    Optional<OwnedTask> find(UUID id) {
        return sql.select(ID, TITLE, COMPLETED, OWNER_ID).from(TABLE).where(withId(id))
                .fetchOptional(row -> new OwnedTask(task(row), row.get(OWNER_ID)));
    }

    void create(long ownerId, TaskInput input) {
        UUID id = UUID.randomUUID();
        database.transaction(transaction -> {
            transaction.insertInto(TABLE, ID, TITLE, COMPLETED, OWNER_ID)
                    .values(id, input.title(), input.completed(), ownerId)
                    .execute();
            transaction.insertInto(CREATIONS, TASK_ID).values(id).execute();
        });
    }

    boolean update(UUID id, long ownerId, TaskInput input) {
        return sql.update(TABLE).set(TITLE, input.title()).set(COMPLETED, input.completed())
                .where(withId(id).and(ownedBy(ownerId))).execute() == 1;
    }

    boolean delete(UUID id, long ownerId) {
        return sql.deleteFrom(TABLE).where(withId(id).and(ownedBy(ownerId))).execute() == 1;
    }

    void completeFromQueue(UUID id) {
        sql.update(TABLE).set(COMPLETED, true).where(withId(id).and(COMPLETED.isFalse())).execute();
    }

    private static Condition ownedBy(long ownerId) {
        return OWNER_ID.eq(ownerId);
    }

    private static Condition withId(UUID id) {
        return ID.eq(id);
    }

    private static ListedTask listedTask(Task task, String createdAt) {
        return new ListedTask(task.id(), task.title(), task.completed(), createdAt);
    }

    private static Task task(Record row) {
        return new Task(row.get(ID), row.get(TITLE), row.get(COMPLETED));
    }
}
