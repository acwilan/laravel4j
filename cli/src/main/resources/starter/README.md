# {{APP_NAME}}

A Tasks app built with Laravel4j, PostgreSQL, and Inertia + React.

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
React app and bundles its assets into the JAR. Create an account to manage your own tasks. Re-run `./mvnw package` and restart
the app after changing Java or React code. Stop the database with
`docker compose down`. Compose keeps database contents in its named volume.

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
Tasks from before the ownership migration stay in the database with a null owner
until assigned to an account.

`HTTP_PORT` accepts integers from 0 to 65535. Use 0 to let the OS select a
port. `DB_POOL_SIZE` sets the maximum number of connections in the server's
HikariCP pool and must be a positive integer. `migrate` reads only the database
URL, username, and password. Configuration validation errors name the variable
that needs attention and omit its value.

## Where to make changes

- `Settings` reads environment values into typed settings. `Main` lists the
  providers in startup order.
- `DatabaseProvider` creates the connection pool and Tasks repository.
  `WebProvider` mounts the assets and wires account routes, task routes, and `TaskPolicy`.
- `TaskRoutes` maps server-owned URLs to page and form handlers.
- `TaskInput` declares form rules and `Tasks` contains typed jOOQ queries.
- `frontend/pages` contains the Inertia pages.
- `src/main/resources/db/migration` contains versioned Flyway SQL files. Add a
  new version to change the schema after the first migration has run.

## Feature tests

Use a local PostgreSQL test database. The HTTP suite applies migrations, starts
the packaged app on an available port, exercises CRUD, and checks persistence
across a restart. The browser smoke test starts its own application process on
port 18080. Set `PLAYWRIGHT_PORT` if that port is in use.

```sh
./mvnw verify -Pfeature-tests
npx playwright install chromium
npm run test:browser
```
