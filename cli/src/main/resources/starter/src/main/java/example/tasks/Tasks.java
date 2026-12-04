package example.tasks;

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
    private static final Field<UUID> ID = DSL.field(DSL.name("id"), UUID.class);
    private static final Field<String> TITLE = DSL.field(DSL.name("title"), String.class);
    private static final Field<Boolean> COMPLETED = DSL.field(DSL.name("completed"), Boolean.class);

    private final DSLContext sql;

    Tasks(DSLContext sql) {
        this.sql = sql;
    }

    List<Task> all() {
        return sql.select(ID, TITLE, COMPLETED).from(TABLE).orderBy(TITLE.asc(), ID.asc()).fetch(Tasks::task);
    }

    Optional<Task> find(UUID id) {
        return sql.select(ID, TITLE, COMPLETED).from(TABLE).where(ID.eq(id)).fetchOptional(Tasks::task);
    }

    void create(TaskInput input) {
        sql.insertInto(TABLE, ID, TITLE, COMPLETED)
                .values(UUID.randomUUID(), input.title(), input.completed())
                .execute();
    }

    boolean update(UUID id, TaskInput input) {
        return sql.update(TABLE).set(TITLE, input.title()).set(COMPLETED, input.completed())
                .where(ID.eq(id)).execute() == 1;
    }

    boolean delete(UUID id) {
        return sql.deleteFrom(TABLE).where(ID.eq(id)).execute() == 1;
    }

    private static Task task(Record row) {
        return new Task(row.get(ID), row.get(TITLE), row.get(COMPLETED));
    }
}
