# Laravel4j

Laravel4j is an independent, Java-first web framework inspired by Laravel.
The 0.1 developer preview generates a working Tasks application with explicit
routes, typed PostgreSQL queries, SQL migrations, validation, and Inertia + React.

## Documentation

- [Guides](https://acwilan.github.io/laravel4j-docs/) — searchable application guides.
- [Samples catalog](https://github.com/acwilan/laravel4j-samples) — standalone applications that demonstrate one workflow each.
- [Java API reference](https://acwilan.github.io/laravel4j-docs/api/) — aggregate Javadoc for the public and protected APIs.

## Generate and run an app

Install the `laravel4j` wrapper to generate apps without naming the launcher
JAR. It downloads the verified launcher from GitHub Releases, checks its
checksum, caches it, and forwards the command to `java -jar`.

```sh
# curl
curl -fsSL https://raw.githubusercontent.com/acwilan/laravel4j/main/install.sh | sh

# Homebrew
brew install https://raw.githubusercontent.com/acwilan/laravel4j/main/homebrew/laravel4j.rb
```

Then generate an app with `laravel4j new demo`. Pin the launcher version with
`LARAVEL4J_VERSION` (for example, `LARAVEL4J_VERSION=0.1.0 laravel4j new demo`);
without it the wrapper uses the latest release. The wrapper requires a
published release.

Alternatively, download a tagged release's `laravel4j-cli-<version>.jar` from
[GitHub Releases](https://github.com/acwilan/laravel4j/releases) and use
`java -jar laravel4j-cli-<version>.jar new demo` with the downloaded filename.
The generated app resolves its framework dependencies from Maven Central.

Use Java 25, Node.js 24 with npm, and Docker Compose. From the framework checkout:

```sh
./mvnw install
java -jar cli/target/laravel4j-cli.jar new demo
cd demo
docker compose up -d --wait
./mvnw verify
java -jar target/demo.jar migrate
java -jar target/demo.jar
```

Open [Tasks](http://127.0.0.1:8080/tasks). The generated project includes its own
Maven wrapper and README with configuration and test instructions. On Windows,
use `mvnw.cmd` in place of `./mvnw`.

Choose a starter explicitly by adding `--starter <name>` after the app name.

| Starter | Generated app | Build requirements |
| --- | --- | --- |
| `react` (default) | Authenticated Tasks with Inertia and React | Java 25, Node.js 24, PostgreSQL 18 |
| `vue` | Authenticated Tasks with Inertia and Vue | Java 25, Node.js 24, PostgreSQL 18 |
| `server-rendered` | FreeMarker welcome page at `/` | Java 25 |
| `api` | JSON endpoint at `/api/status` | Java 25 |
| `ai` | Example agent at `/api/demo` using a fake model provider | Java 25 |

For example, run `java -jar cli/target/laravel4j-cli.jar new demo-api --starter api`
to generate the API starter. Its README shows how to build and run the app.
Every starter includes an `AGENTS.md` that points to the bundled guidance from
the same CLI build.

## Write application code

Register routes at startup and give handlers their dependencies through ordinary
Java constructors. The same router serves browser pages and JSON.

```java
var router = new Router();
router.get("/health", request -> Response.json(200, Map.of("status", "ok")));

try (var app = Application.start("127.0.0.1", 8080, router)) {
    app.join();
}
```

- **Core** provides embedded HTTP on Jetty, virtual threads, route groups and
  middleware, bounded JSON decoding, sessions, and Jakarta Bean Validation.
- **Inertia** serves the HTML shell and JSON page responses used by the starter.
  It adds redirects, asset versioning, CSRF checks, and validation errors carried
  across a redirect.
- **CLI** generates a Maven project from the bundled template. The starter
  packages Vite assets in the executable JAR and uses jOOQ, HikariCP, and Flyway
  for PostgreSQL.

## Developer documentation

- [Application guide](docs/application-guide.md) covers routes, Inertia forms,
  database migrations, supported runtimes, and upgrading a generated app.
- [Contributor guide](docs/development.md) covers framework modules, starter
  template changes, and the end-to-end verification workflow. It also explains
  [how to publish and verify releases](docs/development.md#publish-laravel4j).
- [Roadmap](ROADMAP.md) tracks current capabilities, proposed milestones, and
  parity with Laravel PHP.
