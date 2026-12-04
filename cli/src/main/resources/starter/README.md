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
React app and bundles its assets into the JAR. Re-run `./mvnw package` and restart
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

These defaults match the included Compose database. If port 5432 is in use,
set `POSTGRES_PORT` for Compose and point `DB_URL` at that port. The starter
is a local demo with shared task data. Configure an application-specific
database and credentials for other environments.

## Where to make changes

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
