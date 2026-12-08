package example.tasks;

import io.github.acwilan.laravel4j.database.Database;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

final class Tasks {
    private static final Table<Record> TABLE = DSL.table(DSL.name("tasks"));
    private static final Table<Record> CREATIONS = DSL.table(DSL.name("task_creations"));
    private static final Field<UUID> TASK_ID = DSL.field(DSL.name("task_id"), UUID.class);
    private static final Field<UUID> ID = DSL.field(DSL.name("id"), UUID.class);
    private static final Field<String> TITLE = DSL.field(DSL.name("title"), String.class);
    private static final Field<Boolean> COMPLETED = DSL.field(DSL.name("completed"), Boolean.class);

    private static final Field<Long> OWNER_ID = DSL.field(DSL.name("owner_id"), Long.class);

    record OwnedTask(Task task, Long ownerId) {}

    private final Database database;
    private final DSLContext sql;

    Tasks(Database database) {
        this.database = database;
        this.sql = database.sql();
    }

    List<Task> forOwner(long ownerId) {
        return sql.select(ID, TITLE, COMPLETED).from(TABLE).where(OWNER_ID.eq(ownerId))
                .orderBy(TITLE.asc(), ID.asc()).fetch(Tasks::task);
    }

    Optional<OwnedTask> find(UUID id) {
        return sql.select(ID, TITLE, COMPLETED, OWNER_ID).from(TABLE).where(ID.eq(id))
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
                .where(ID.eq(id).and(OWNER_ID.eq(ownerId))).execute() == 1;
    }

    boolean delete(UUID id, long ownerId) {
        return sql.deleteFrom(TABLE).where(ID.eq(id).and(OWNER_ID.eq(ownerId))).execute() == 1;
    }

    private static Task task(Record row) {
        return new Task(row.get(ID), row.get(TITLE), row.get(COMPLETED));
    }
}
