package example.tasks;

import io.github.acwilan.laravel4j.database.Database;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Populates the Tasks database with optional demo data. */
final class DemoSeeder {
    private static final OffsetDateTime CREATED_AT = OffsetDateTime.parse("2025-01-01T00:00:00Z");

    private DemoSeeder() {
    }

    static void seed(Database database, String email) {
        database.transaction(transaction -> {
            var accountEmail = field(name("email"), String.class);
            long owner = transaction.select(field(name("id"), Long.class))
                    .from(table(name("laravel4j_users"))).where(accountEmail.eq(email))
                    .fetchOptional().orElseThrow(() -> new IllegalArgumentException("Seed account does not exist."))
                    .value1();
            task(owner, email, "review", "Review the Tasks starter").createIfMissing(transaction);
            task(owner, email, "create", "Create a Tasks account").completed().createIfMissing(transaction);
        });
    }

    private static TaskFactory task(long owner, String email, String key, String title) {
        var id = UUID.nameUUIDFromBytes(("laravel4j:demo:" + key + ":" + email).getBytes(StandardCharsets.UTF_8));
        return TaskFactory.forOwner(owner, title).withId(id).createdAt(CREATED_AT);
    }
}
