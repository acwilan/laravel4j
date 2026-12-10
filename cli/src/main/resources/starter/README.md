# {{APP_NAME}}

A Tasks app built with Laravel4j, PostgreSQL, and Inertia + {{FRONTEND}}.

## Run locally

Use Java 25 on your PATH, Node.js 24 with npm, and Docker Compose. Install the
Laravel4j {{FRAMEWORK_VERSION}} artifacts into your local Maven repository by
running `./mvnw install` in the framework checkout.

```sh
docker compose up -d --wait
./mvnw verify
java -jar target/{{APP_NAME}}.jar migrate
java -jar target/{{APP_NAME}}.jar
```

Open [http://127.0.0.1:8080/tasks](http://127.0.0.1:8080/tasks). Maven builds the
{{FRONTEND}} app and bundles its assets into the JAR. Create an account to manage your own tasks. Re-run `./mvnw package` and restart
the app after changing Java or {{FRONTEND}} code. Stop the database with
`docker compose down`. Compose keeps database contents in its named volume.

### Application commands

```sh
java -jar target/{{APP_NAME}}.jar --help
java -jar target/{{APP_NAME}}.jar help serve
java -jar target/{{APP_NAME}}.jar serve --host 127.0.0.1 --port 8081
```

`serve` accepts an integer port from 0 through 65535. The host and port flags
override the corresponding environment variables. `db:seed` and `assign-task`
prompt for missing arguments in a terminal. Pass all arguments and
`--no-interaction` (or `-n`) in scripts so the command always runs without input.
Exit codes are 0 for success or help, 1 for execution failure, and 2 for invalid
or missing input.

### Configuration

| Environment variable | Local default |
| --- | --- |
| `HTTP_HOST` | `127.0.0.1` |
| `HTTP_PORT` | `8080` |
| `DB_URL` | `jdbc:postgresql://127.0.0.1:5432/laravel4j` |
| `DB_USER` | `laravel4j` |
| `DB_PASSWORD` | `laravel4j` |
| `DB_POOL_SIZE` | `10` |

These defaults match the included Compose database. If port 5432 is in use,
set `POSTGRES_PORT` for Compose and point `DB_URL` at that port. Configure an application-specific database and credentials for other environments.

`HTTP_PORT` accepts integers from 0 to 65535. Use 0 to let the OS select a
port. `DB_POOL_SIZE` sets the maximum number of connections in the server's
HikariCP pool and must be a positive integer. Migration commands read only the
database URL, username, and password. Configuration validation errors name the variable
that needs attention and omit its value.

## Run and inspect the queue

```sh
java -jar target/{{APP_NAME}}.jar migrate
java -jar target/{{APP_NAME}}.jar queue:work
java -jar target/{{APP_NAME}}.jar queue:status
java -jar target/{{APP_NAME}}.jar queue:failed
java -jar target/{{APP_NAME}}.jar queue:inspect "$job_id"
java -jar target/{{APP_NAME}}.jar queue:retry "$job_id"
```

The starter defaults to PostgreSQL. Set `QUEUE_BACKEND=redis` and `REDIS_URL`
to use Redis, or set `QUEUE_BACKEND=sqs` and `SQS_QUEUE_URL` to use a standard
SQS queue with the AWS SDK's default region and credential chains.
Use `queue:work --help` for the lease, idle poll, and single-poll options.
The starter registers a `task.complete` handler with a task UUID as its
payload. Dispatch and register additional handlers using the
[application guide](https://github.com/acwilan/laravel4j/blob/main/docs/application-guide.md#queue-background-jobs).
Jobs are delivered at least once, so handlers must be idempotent.

## Inspect and validate migrations

```sh
java -jar target/{{APP_NAME}}.jar migrate:status
java -jar target/{{APP_NAME}}.jar migrate:validate
```

Both commands leave the database intact. Status lists migrations and exits with
`0` when the report succeeds. Validation checks the packaged migrations against
the database history and exits with `0` for consistent history, including on a
fresh schema with pending migrations. A checksum mismatch exits with `1` and
prints the affected migration. Connection and command errors also exit with `1`.

## Seed demo tasks

After running `migrate` and registering a development account, seed two demo
tasks for that account with the packaged app.

```sh
java -jar target/{{APP_NAME}}.jar db:seed owner@example.test
```

The command requires an existing account and uses the configured database.
Each account gets stable task IDs and fixed creation timestamps. Rerunning the
command preserves existing tasks, including edits, and recreates deleted demo
tasks. The seed runs in a single transaction.

## Assign tasks from an older installation

Back up the database and run the packaged app's `migrate` command against it.
The ownership migration preserves existing tasks. Rows without an owner stay
hidden from all accounts until assigned.

Have each intended owner register, then use your database console to identify
the unowned rows and match their IDs to the intended accounts.

```sql
SELECT id, title, completed FROM tasks WHERE owner_id IS NULL ORDER BY title, id;
```

With the same `DB_URL`, `DB_USER`, and `DB_PASSWORD` used for migration, run
one command per task.

```sh
java -jar target/{{APP_NAME}}.jar assign-task 01234567-89ab-cdef-0123-456789abcdef owner@example.test
```

The command exits with an error if the task is missing, already owned, or the
account does not exist. After a successful assignment, the owner sees the task
on their next visit to `/tasks`.

## Where to make changes

- `Settings` reads environment values into typed settings. `Main` lists the
  providers in startup order.
- `DatabaseProvider` opens the framework database pool. `Tasks.create` uses a
  transaction to store a task and its creation timestamp together.
  `WebProvider` mounts the assets and wires account routes, task routes, and `TaskPolicy`.
- `TaskRoutes` maps server-owned URLs to page and form handlers.
- `TaskInput` declares form rules and `Tasks` contains typed jOOQ queries.
- `frontend/pages` contains the Inertia pages.
- `src/main/resources/db/migration` contains versioned Flyway SQL files. Add a
  new version to change the schema after the first migration has run.

## Feature tests

Use a local PostgreSQL test database with a role that can create schemas.
`TasksIT` shows how to use `PostgresFixture` to migrate and clean up a schema
per test and `InertiaTestClient` to keep cookies and CSRF tokens across
requests. It also demonstrates the redirect and validation assertion helpers.
The Chromium suite checks isolation using independent sessions and starts its
own application process on port 18080. Set `PLAYWRIGHT_PORT` if that port is in use.

```sh
./mvnw verify -Pfeature-tests
java -jar target/{{APP_NAME}}.jar migrate
npx playwright install chromium
npm run test:browser
```

## Account email

Run `docker compose --profile mail up -d` to start the local database and
Mailpit. Open the captured messages at <http://127.0.0.1:8025>. Registration
sends a verification email, and signed-in users can request a new link from
**Email verification**. Existing accounts can use the same page. Users can
continue managing tasks while their address awaits verification.

Use **Forgot password?** on the sign-in page to request a reset. The confirmation
is the same for every address. Reset links expire after 30 minutes, verification
links expire after 60 minutes, and requesting a fresh link supersedes the previous
one. Each link requires confirmation in the browser. A successful password reset
revokes all current sign-ins for that account.

Run `java -jar target/<app-name>.jar migrate` before serving an upgraded
database. Configure `APP_URL` as the public HTTPS origin used in email links
(the local default is `http://127.0.0.1:8080`). Configure `SMTP_HOST`,
`SMTP_PORT`, and `MAIL_FROM` for your relay. The default local relay is
`127.0.0.1:1025` with sender `tasks@example.test`. Set
`SMTP_STARTTLS=true` for a relay that requires STARTTLS, and set
`SMTP_USERNAME` and `SMTP_PASSWORD` if the relay authenticates clients.
Delivery runs in the background. If delivery fails, request a fresh link.

## Deploy the packaged app

Build with Java 25 and Node.js 24 using `./mvnw package`. Deploy the same
`target/{{APP_NAME}}.jar` to the web and worker environments. Supply production
database credentials, the public HTTPS `APP_URL`, and any SMTP or queue
settings through the process supervisor. Run migrations once per release
before starting the new processes.

```sh
java -jar target/{{APP_NAME}}.jar migrate
# Web service
java -jar target/{{APP_NAME}}.jar serve --host 0.0.0.0 --port 8080
# Separate worker service
java -jar target/{{APP_NAME}}.jar queue:work
```

Put the web service behind an HTTPS reverse proxy. Configure its liveness
probe with `GET /health/live` and readiness probe with `GET /health/ready`.
Liveness checks that HTTP is responding. Readiness checks whether the web
process can borrow and validate a PostgreSQL connection. It returns 503
while that dependency is unavailable. Probe responses contain only a status
and disable caching. The worker runs independently and exposes no HTTP port.

Send SIGTERM to each service's JVM and configure the supervisor to wait
before forcing termination. The web process stops Jetty and closes its
providers. The worker stops taking jobs and waits for its current poll or
job to finish. Allow enough time for the configured queue poll and your
longest expected job. If a worker is killed, unacknowledged jobs can be
retried after their lease expires.

Collect process stdout and stderr in your supervisor. Unexpected request
failures emit a JSON message through the JVM system logger with the event,
HTTP method, exception type, and source location. The logger may add its own
prefix. Clients receive a generic 500 response.
