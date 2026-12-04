# Developing Laravel4j

Use this guide when changing the framework or the template that the CLI generates.
If you are working inside a generated app, see the [application guide](application-guide.md).

## Build from the repository

Use Java 25 for the Maven reactor. Building the generated frontend also requires
Node.js 24 and npm. The end-to-end workflow uses PostgreSQL 18, which the starter
can launch with Docker Compose.

From the repository root:

```sh
java -version
./mvnw -version
./mvnw verify
```

Check that both commands report Java 25. On Windows, use `mvnw.cmd` for Maven
commands.

| Module | Responsibility | Where to test changes |
| --- | --- | --- |
| [core](../core/pom.xml) | Jetty lifecycle, routing, middleware, request and response types, sessions, and validation | `ApplicationTest` |
| [inertia](../inertia/pom.xml) | HTML and JSON page responses, asset versions, redirects, CSRF, and validation errors | `InertiaTest` |
| [cli](../cli/pom.xml) | Executable project generator and the files copied into each starter | Generate a fresh app and run its HTTP and browser tests |

Run `./mvnw -pl core -am test` for core changes or
`./mvnw -pl inertia -am test` for adapter changes. Both modules exercise HTTP
against embedded Jetty on an available local port.

Use AssertJ for Java assertions and Playwright's `expect` for browser assertions.
Mark setup, the action under test, and assertions with `Given`, `When`, and
`Then` comments. Keep one action in `When` where possible. A sequence belongs
together when the behavior depends on it, such as a follow-up request after a
connection closes.

## Change the starter template

Edit [the bundled starter](../cli/src/main/resources/starter/) in the framework
checkout. When adding, moving, or removing a starter file, update the
[generator file list](../cli/src/main/resources/starter.files).

The CLI copies each listed resource. It converts the template's `gitignore`
to `.gitignore` and substitutes the generated app name and framework version
in the template POM, README, and Playwright config. If dependencies in the
template's `package.json` change, regenerate its `package-lock.json` with
`npm install --package-lock-only` from the template directory. The generated
build uses `npm ci`.

Install the updated framework artifacts before regenerating an app. The
generated POM resolves the framework version from the local Maven repository,
so use the same Maven repository for both builds.

## Verify a fresh generated app

Run these commands from the framework checkout in a POSIX shell. The scratch
directory keeps the generated project outside the repository.

```sh
./mvnw install
framework_dir="$(pwd)"
scratch_dir="$(mktemp -d "${TMPDIR:-/tmp}/laravel4j-dev.XXXXXX")"
cd "$scratch_dir"
java -jar "$framework_dir/cli/target/laravel4j-cli.jar" new demo
cd demo
docker compose up -d --wait
./mvnw verify -Pfeature-tests
npx playwright install chromium
npm run test:browser
docker compose down
```

The HTTP feature test prepares the schema before Playwright runs. When running
the browser test on its own, build the app with `./mvnw package` and run
`java -jar target/demo.jar migrate` first. On Linux, Playwright can install
Chromium's system dependencies with `npx playwright install --with-deps chromium`.
The [CI workflow](../.github/workflows/verify.yml) runs the same build and test
sequence.

To use an existing PostgreSQL 18 test database, set `DB_URL`, `DB_USER`, and
`DB_PASSWORD` before running the suites. If the Compose host port is occupied,
set `POSTGRES_PORT` for Compose and use that port in `DB_URL`.
`docker compose down` stops the local database and preserves its named volume.
