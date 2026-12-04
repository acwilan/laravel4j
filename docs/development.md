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

## Publish Laravel4j

The [Release workflow](../.github/workflows/release.yml) publishes the parent
POM and the `laravel4j-core`, `laravel4j-inertia`, and `laravel4j-cli` artifacts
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
projects. The POMs on `main` retain their development version. Update those
POMs to the next `-SNAPSHOT` version in a separate commit when starting the
next development cycle.

Check the GitHub Actions run and the deployment in Central Portal. If a run
fails, check the deployment status and validation details before rerunning it.
Rerun the failed job after a transient failure or after correcting credentials.
If the deployment is still publishing, wait for it to finish. If it is already
published, verify the published artifacts. A source or build fix requires a new
commit and a new release tag. Published versions are immutable.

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
`-Pfeature-tests`. Run `npx playwright install chromium` and
`npm run test:browser`, then stop PostgreSQL with `docker compose down`.
