# Building a Laravel4j application

Start with the [README quickstart](../README.md#generate-and-run-an-app) to
generate and run the Tasks app. The examples below use the generated `demo`
project and its `example.tasks` Java package.

## Find the application code

| File in the generated app | Purpose |
| --- | --- |
| `src/main/java/example/tasks/Main.java` | Reads settings, creates the data source, mounts Vite assets, registers routes, and starts Jetty. |
| `src/main/java/example/tasks/TaskRoutes.java` | Maps HTTP requests to handlers and chooses JSON responses, Inertia pages, or redirects. |
| `src/main/java/example/tasks/TaskInput.java` and `Task.java` | Define form input and stored task data as Java records. |
| `src/main/java/example/tasks/Tasks.java` | Queries PostgreSQL through jOOQ and maps results to task records. |
| `src/main/resources/db/migration/` | Holds versioned Flyway SQL migrations. |
| `frontend/main.tsx` and `frontend/pages/` | Resolve Inertia component names and render React pages. |

Construct services in `Main` and pass them to route classes through their
constructors. For example, `TaskRoutes` receives a repository, an Inertia adapter,
and a validator.

## Add a JSON route

Add this line inside `TaskRoutes.register`. The generated class already imports
`Response` and has access to the `tasks` repository.

```java
router.get("/api/tasks", request -> Response.json(200, tasks.all()));
```

Rebuild with `./mvnw package`, restart the application JAR, and request the new
route.

```sh
curl -i http://127.0.0.1:8080/api/tasks
```

Register method-specific routes with `get`, `post`, `patch`, `delete`, or
`on(method, path, handler)`. A path such as `/tasks/{id}/edit` exposes its ID
through `request.pathParam("id")`. Use `router.group(prefix, middleware, routes -> …)`
to apply a shared path prefix and middleware to related routes. Middleware can
call the next handler or return a response directly.

## Render and submit an Inertia page

Register browser routes in a group using `inertia.middleware()`. Return
`inertia.render(request, "Tasks/Index", Map.of("tasks", tasks.all()))` from a
handler and register the same component name in the page map in
`frontend/main.tsx`. The first visit receives the HTML shell and bundled assets.
Subsequent Inertia visits receive a JSON page object.

For a form like the starter's task editor, follow the existing create handler.

1. Read the JSON body into a record with `request.json(TaskInput.class)`.
2. Call `validation.errors(input)` to get field messages from Jakarta Bean
   Validation annotations.
3. If validation fails, return `inertia.invalid(request, "/tasks/new", errors)`.
   The adapter stores the errors in the session and redirects to the form.
4. Save valid input through the repository, then return
   `inertia.redirect(request, "/tasks")`.

The browser sends the page's `csrfToken` prop in the `X-CSRF-Token` header when
submitting a protected mutation. The starter's `useForm` calls show how to send
the header and display field errors. A request with a missing or invalid token
receives `403`. Malformed JSON receives `400`, while a body with an unsupported
content type receives `415`. The JSON reader accepts up to 1 MiB per body.

## Change the schema and rebuild

Add a new SQL file under `src/main/resources/db/migration`, such as
`V2__add_task_priority.sql`. Flyway tracks applied migrations, so make follow-up
schema changes in a new version. Update the Java record and the typed fields in
`Tasks` when the application starts using the new column.

```sh
./mvnw package
java -jar target/demo.jar migrate
java -jar target/demo.jar
```

The migration and server commands read the same `DB_URL`, `DB_USER`, and
`DB_PASSWORD` settings. Set `HTTP_HOST` and `HTTP_PORT` to change the bind address.
The generated README lists the defaults and how to change the Compose database
port. Rebuilding the JAR also rebuilds the frontend and packages its Vite manifest
and hashed assets.

## Test application changes

From the generated app, with a local PostgreSQL test database available:

```sh
./mvnw verify -Pfeature-tests
npx playwright install chromium
npm run test:browser
```

`TasksIT` starts the packaged application and exercises the HTTP routes, migrations,
and a restart. `browser/tasks.spec.ts` tests the same app through Chromium. Set
`PLAYWRIGHT_PORT` if the browser test server's default port, `18080`, is in use.
