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
| [core](../core/pom.xml) | Typed environment configuration, provider and Jetty lifecycle, routing, middleware, HTTP types, sessions, and validation | `EnvironmentTest`, `RouterTest`, `ApplicationTest`, `RequestTest` |
| [database](../database/pom.xml) | PostgreSQL environment settings, HikariCP pooling, and jOOQ transactions | Generated app `SettingsTest` and `TasksIT` |
| [inertia](../inertia/pom.xml) | HTML and JSON page responses, asset versions, redirects, CSRF, validation errors, partial reloads, deferred props, and optional SSR | `InertiaTest` |
| [storage](../storage/pom.xml) | Local and S3 file storage, bounded image decoding, and transforms | `LocalStorageTest`, `S3StorageTest`, `ImagesTest` |
| [cli](../cli/pom.xml) | Executable project generator and the files copied into each starter | Generate a fresh app and run its settings, HTTP, and browser tests |

Run `./mvnw -pl core -am test` for core changes or
`./mvnw -pl inertia -am test` for adapter changes. Both modules exercise HTTP
against embedded Jetty on an available local port.

Run `./mvnw -pl storage -am test` for storage and image changes. The S3 test
uses a loopback HTTP endpoint and synthetic credentials.

`ConcurrencyTest` exercises bounded virtual-thread batches and cancellation.
`ProcessesTest` launches a Java subprocess to verify argument handling, output,
exit status, timeouts, and cleanup. Those tests use the same JDK as Maven.
`OutboundHttpClientTest` uses a loopback HTTP server to cover deadlines,
JSON, retry decisions, and HTTP errors. It also covers the injected test
substitute.

To run the session and API authentication tests, point `SESSION_TEST_DB_URL` at a
dedicated PostgreSQL 18 test database, set `DB_USER` and `DB_PASSWORD`, and
run `./mvnw -pl inertia -am test`. The suite creates Jetty's session table and the
account tables and exercises expiration, renewal, logout, CSRF, and validation
flash over HTTP. The API authentication tests use scoped bearer tokens and a
fake OAuth provider to exercise state and account linking across instances
without provider credentials. CI runs both suites against the starter's
Compose database.

Use AssertJ for Java assertions and Playwright's `expect` for browser assertions.
Mark setup, the action under test, and assertions with `Given`, `When`, and
`Then` comments. Keep one action in `When` where possible. A sequence belongs
together when the behavior depends on it, such as a follow-up request after a
connection closes.

## Build the Java API reference

Use Java 25 and run the Maven wrapper from the repository root.

```sh
./mvnw -B -ntp -Papi-reference clean javadoc:aggregate
```

The documentation site copies the entire `target/apidocs/` directory to its
API reference destination and uses `index.html` as the entry point. The
published [Java API reference](https://acwilan.github.io/laravel4j-docs/api/)
is served alongside the [guides](https://acwilan.github.io/laravel4j-docs/).
The index and search cover the public and protected APIs of all ten reactor
modules.

Run the same coverage and link checks as the Verify workflow from the repository
root. The link check uses Python 3.9 or later.

```sh
java .github/scripts/CheckJavadoc.java
python3 .github/scripts/check-javadoc-links.py target/apidocs
```

Every named production type needs a Javadoc description, including internal and
starter types. Public and protected declarations in exported types also need
Javadoc and can inherit a description from an overridden declaration.
Test sources are outside the coverage check. The aggregate build checks Javadoc
references during generation, and the link check follows local files and HTML
anchors in the generated output. The `publication-artifacts` profile separately
attaches per-module Javadoc JARs.

## Change the starter template

Edit [the bundled starter](../cli/src/main/resources/starter/) in the framework
checkout. When adding, moving, or removing a starter file, update the
[generator file list](../cli/src/main/resources/starter.files).

The CLI copies each listed resource. It converts the template's `gitignore`
to `.gitignore` and substitutes the generated app name and framework version
in the template POM, README, Playwright config, and generated guidance. Edit
the [AI development guide](ai-development.md) here to update the copy bundled
by the CLI. If dependencies in the
template's `package.json` change, regenerate its `package-lock.json` with
`npm install --package-lock-only` from the template directory. The generated
build uses `npm ci`.

Install the updated framework artifacts before regenerating an app. The
generated POM resolves the framework version from the local Maven repository,
so use the same Maven repository for both builds.

## Verify database compatibility

```sh
./mvnw -pl database -am test
DATABASE_CONTAINER_TESTS=true ./mvnw -pl database -am test
```

The first command exercises named connection selection, Flyway migrations, and
transactional CRUD with file-backed SQLite. The second also starts PostgreSQL
18, MySQL 8.4, MariaDB 11.4, and SQL Server 2022 with Docker. Use a Docker host
that can run the SQL Server AMD64 image. The test accepts Microsoft's SQL
Server container license terms when starting that image. GitHub's Verify
workflow runs all five engines.

Use Docker for a focused PostgreSQL workflow integration test run.

```sh
DATABASE_CONTAINER_TESTS=true ./mvnw -pl database -am test -Dtest=PostgresWorkflowsTest -Dsurefire.failIfNoSpecifiedTests=false
```

## Verify Redis and MongoDB integrations

Run the optional modules against disposable Redis and MongoDB containers.
Docker must be running.

```bash
DATABASE_CONTAINER_TESTS=true ./mvnw -pl redis,mongodb -am test
```

The Verify workflow enables these tests through the same environment variable
as the SQL compatibility tests. See the
[application integration guide](application-guide.md#add-redis-or-mongodb)
for dependency and environment settings.

## Verify cache stores and locks

Run the shared store contract against memory, PostgreSQL 18, and Redis with
Docker running.

```bash
DATABASE_CONTAINER_TESTS=true ./mvnw -pl redis -am test -Dtest=CacheStoreContractTest -Dsurefire.failIfNoSpecifiedTests=false
```

Omit `DATABASE_CONTAINER_TESTS` to run the in-memory cases alone. The suite
checks expiration, atomic insertion and acquisition, and release by owner
token across store instances.

## Verify mail and notifications

Run `./mvnw -pl messaging -am test` for channel routing and the in-memory
fakes. The generated app's feature suite exercises account links with the mail
fake and runs queued notification delivery and failure reporting against
PostgreSQL.

## Verify AI providers

Run `./mvnw -pl ai -am test` to exercise the scripted fake and the OpenAI
adapter. The adapter tests use a loopback HTTP server for JSON requests,
streaming, cancellation, and provider failures. The suite needs no provider
credentials or external service. See the [application guide](application-guide.md#add-an-ai-provider)
for setup and capability limits.

## Verify MCP endpoints

Run `./mvnw -pl mcp -am test` for the MCP endpoint suite. It runs against an
embedded HTTP server and covers explicit mounting, protocol initialization,
policy-filtered discovery, schema validation, typed invocation, and access
denials. No external MCP server or credentials are required.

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
java -jar target/demo.jar migrate
npx playwright install chromium
npm run test:browser
docker compose down
```

The browser suite verifies deferred props and partial reloads using the
official Inertia client. Repeat the generated-app checks in a fresh directory
with `new demo-vue --starter vue` to verify the Vue client. Stop the React
starter's PostgreSQL service before bringing up the Vue starter's service on
the same port.

The server-rendered, API-only, and AI starters build with Java 25. The verification
workflow builds each app independently and checks its first route. From the
scratch directory above, use the same smoke tests locally:

```sh
cd "$scratch_dir"
for starter in server-rendered api ai; do
  java -jar "$framework_dir/cli/target/laravel4j-cli.jar" new "$starter" --starter "$starter"
  (
    cd "$starter"
    ./mvnw verify
    bash "$framework_dir/.github/scripts/smoke-starter.sh" "$starter" "target/$starter.jar"
  )
done
```

In either Tasks starter, point the test server at an unused local port to verify the client-side
fallback with SSR configured:

```sh
INERTIA_SSR_ENDPOINT=http://127.0.0.1:13715/render npm run test:browser
```

To verify SSR and hydration, run `npm run build:ssr` and
`node target/ssr/ssr.js` in the generated project, then run:

```sh
INERTIA_SSR_ENDPOINT=http://127.0.0.1:13714/render PLAYWRIGHT_EXPECT_SSR=true npm run test:browser
```

Use `java -jar "$framework_dir/cli/target/laravel4j-cli.jar" --help` for
generator usage. The generated project's `CommandsTest` cases run without
PostgreSQL and cover help, argument errors, and prompting. Run them with
`./mvnw test -Dtest=CommandsTest,SourceGeneratorTest` from the generated
project. The generator tests cover scaffold placement, invalid names, and
preservation of an edited file on repeat generation. The feature suite
also checks the sample extension route, server-rendered About page, and its
Vite stylesheet through the packaged app. `QueueIT`
runs against PostgreSQL and checks worker process restart, lease recovery,
concurrent claims, backoff, failed-job commands, graceful process shutdown,
and dispatch through `schedule:run`. Core's `SchedulerTest` covers cron and
timezone boundaries. `CacheStoreContractTest` checks that two schedulers
sharing a cache deduplicate an occurrence and skip a later occurrence while
the first run holds its lease.
Run all queue contract cases against PostgreSQL, Redis, and an ElasticMQ SQS
emulator from the generated project:

```sh
docker compose --profile queues up -d --wait
QUEUE_BACKEND_TESTS=true ./mvnw verify -Pfeature-tests -Dit.test=QueueIT,QueueBackendIT
docker compose --profile queues down
```

The contract suite creates a unique Redis namespace and SQS queue per case.
It uses PostgreSQL schemas for both PostgreSQL jobs and the SQS failure
journal. The Redis and SQS cases run when `QUEUE_BACKEND_TESTS=true`.
Verify enables them for the starter generated from the current checkout.

Java feature tests create and drop a PostgreSQL schema per test. Use a test
role with permission to create schemas. Playwright uses the app’s configured
schema, which the explicit migration prepares. When running the browser test
on its own, build the app with `./mvnw package` and migrate it first. On Linux,
Playwright can install Chromium's system dependencies with
`npx playwright install --with-deps chromium`.
The [CI workflow](../.github/workflows/verify.yml) runs the same build and test
sequence on pull requests and pushes to `main`. The Release workflow also calls
it during release verification.

To use an existing PostgreSQL 18 test database, set `DB_URL`, `DB_USER`, and
`DB_PASSWORD` before running the suites. If the Compose host port is occupied,
set `POSTGRES_PORT` for Compose and use that port in `DB_URL`.
`docker compose down` stops the local database and preserves its named volume.

Use the starter's `TaskFactory.forOwner(ownerId, title)` in feature tests to
build an independent task fixture. Chain `withId`, `completed`, and
`createdAt` to set fixture state, then pass `fixture::create` to
`Database.transaction`. Register an account in the test's isolated schema
before creating owned tasks. The demo seed is optional.

## Publish Laravel4j

The [Release workflow](../.github/workflows/release.yml) publishes the parent
POM and the `laravel4j-core`, `laravel4j-database`, `laravel4j-inertia`, and `laravel4j-cli` artifacts
under `io.github.acwilan.laravel4j`. Each run verifies the framework and a fresh
generated app before deploying.

### Set up publishing

1. Sign in to [Sonatype Central Portal](https://central.sonatype.com/) with the
   `acwilan` GitHub account, confirm access to the `io.github.acwilan` namespace,
   and enable snapshots in the namespace settings. Generate a Portal user token.
   See [namespace registration](https://central.sonatype.org/register/namespace/)
   and [snapshot setup](https://central.sonatype.org/publish/publish-portal-snapshots/).
2. In GitHub **Settings → Environments**, create `maven-snapshots` for the `main`
   branch and `maven-release` for `v*` tags. Add `CENTRAL_USERNAME` and
   `CENTRAL_PASSWORD` to each environment using the Portal token's username and
   password. Restrict creation of `v*` tags to release maintainers.
3. Create a release signing key and publish its public key as described in
   [Sonatype's signing guide](https://central.sonatype.org/publish/requirements/gpg/).
   In `maven-release`, store the output of
   `gpg --armor --export-secret-keys <fingerprint>` as `MAVEN_GPG_KEY` and the
   key's passphrase as `MAVEN_GPG_PASSPHRASE`.
4. Under **Settings → Actions → General → Workflow permissions**, enable
   **Allow GitHub Actions to create and approve pull requests** so the release
   workflow can open the snapshot version PR.

### Publish a nightly snapshot

The workflow is scheduled for `06:17 UTC` daily (12:17 a.m. in Guatemala). It
publishes the current `main` commit using the reactor's checked-in `-SNAPSHOT`
version. To publish on demand, select **Actions → Release → Run workflow** and
choose `main`. Use a new manual run to publish the latest `main` after a failed
nightly. Maven's `-U` option refreshes a previously cached snapshot.

### Publish a tagged release

Once the release workflow is on `main`, choose a new `vMAJOR.MINOR.PATCH`
version and tag a verified commit from that branch. Run these commands from the
repository root, substituting the intended version:

```sh
git fetch origin main
git tag -a v0.1.0 origin/main -m 'Release v0.1.0'
git push origin refs/tags/v0.1.0
```

CI uses the tag's version for the whole reactor and for the CLI's generated
projects. After Maven Central confirms publication, a separate job downloads
the launcher into an empty Maven cache, generates a starter, and builds,
migrates, and tests it using the public artifacts. The workflow then attaches
the verified executable JAR and its SHA-256 checksum to the GitHub release
for that tag.

The workflow also opens a PR against `main` to sync the reactor to the released
version with `-SNAPSHOT` appended. For example, `v1.2.3` produces a PR for
`1.2.3-SNAPSHOT`. If `main`
already has that version, the workflow skips the PR. Review and merge the PR
to switch subsequent nightlies to the new version. If GitHub asks for approval,
select **Approve workflows to run** on the PR to start its checks.

Check the GitHub Actions run and the deployment in Central Portal. If a run
fails, check the deployment status and validation details before rerunning it.
Rerun the failed job after a transient failure or after correcting credentials.
If the deployment is still publishing, wait for it to finish. If it is already
published, verify the published artifacts. A source or build fix requires a new
commit and a new release tag. Published versions are immutable.

If the public verification, launcher, or snapshot PR job fails after Maven
Central publishes the release, fix the cause and rerun the failed jobs. The
launcher job resumes a draft release and reuses uploaded assets. The snapshot
PR job can reuse an existing branch or PR for the same tag.

### Verify the published CLI and starter

From the framework checkout, download the CLI into a scratch directory with
an empty Maven cache. Use the published version in the command below.

```sh
framework_dir="$(pwd)"
release_dir="$(mktemp -d "${TMPDIR:-/tmp}/laravel4j-release.XXXXXX")"
version=0.1.0
cd "$release_dir"
"$framework_dir/mvnw" -B -ntp -U -Dmaven.repo.local="$release_dir/m2" \
  org.apache.maven.plugins:maven-dependency-plugin:3.7.0:copy \
  -Dartifact="io.github.acwilan.laravel4j:laravel4j-cli:$version" \
  -Dmdep.useBaseVersion=true -DoutputDirectory=.
java -jar "laravel4j-cli-$version.jar" new demo
cd demo
./mvnw -B -ntp -U -Dmaven.repo.local="$release_dir/m2" verify
```

For a nightly, set `version` to the published `-SNAPSHOT` version and add
`-s "$release_dir/snapshots.xml"` to both Maven commands. Save these settings
as `snapshots.xml` in the scratch directory before downloading the CLI:

```xml
<settings>
    <profiles>
        <profile>
            <id>central-snapshots</id>
            <repositories>
                <repository>
                    <id>central-snapshots</id>
                    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
                    <releases><enabled>false</enabled></releases>
                    <snapshots><enabled>true</enabled></snapshots>
                </repository>
            </repositories>
        </profile>
    </profiles>
    <activeProfiles>
        <activeProfile>central-snapshots</activeProfile>
    </activeProfiles>
</settings>
```

To run the full smoke test in the downloaded starter, start PostgreSQL with
`docker compose up -d --wait` and repeat the final Maven command with
`-Pfeature-tests`. Run `java -jar target/demo.jar migrate`,
`npx playwright install chromium`, and `npm run test:browser`, then stop
PostgreSQL with `docker compose down`.

For a release with upgrade instructions, repeat the checks on an existing
app built with the previous supported version. Use a test database with at least
one existing task and a starter with a local customization. After following the
[application upgrade steps](application-guide.md#upgrade-an-existing-preview-app),
check that the task and customization are present and that the app still starts
against the same database. When upgrading from the shared Tasks starter, check
that the legacy task is hidden after migration and appears only for the account
selected by [the assignment command](application-guide.md#authorization-policies).

### Install and update the CLI wrapper

The `bin/laravel4j` wrapper, `install.sh`, and `homebrew/laravel4j.rb` formula
let users install a `laravel4j` command with `curl` or Homebrew instead of
naming the launcher JAR. The wrapper downloads the verified
`laravel4j-cli-<version>.jar` and its `.sha256` from the GitHub release into
`$LARAVEL4J_HOME` (default `~/.cache/laravel4j`), checks the checksum, caches
it, and forwards its arguments to the JVM. It resolves the latest release
unless `LARAVEL4J_VERSION` is set.

For each tagged release, update `homebrew/laravel4j.rb` to point at the new
tag and record the new `sha256` of `bin/laravel4j`:

```sh
git tag v0.1.0 origin/main  # after release verification, as usual
shasum -a 256 bin/laravel4j  # update the formula url and sha256
```

`LARAVEL4J_BASE_URL` is an internal override used by the
`smoke-cli-wrapper.sh` test to exercise the wrapper against a local fixture
without a published release. The Verify workflow runs that smoke test against
the freshly built `cli/target/laravel4j-cli.jar`.

### Test account email locally

Run `docker compose --profile mail up -d` in a fresh generated starter to
capture account email in Mailpit at `http://127.0.0.1:8025`. Build and migrate
the app before starting it. The starter's README documents SMTP settings and
the public origin used to construct links. The feature tests use an in-memory
mail sink and PostgreSQL, so they can inspect issued links without an SMTP server.
