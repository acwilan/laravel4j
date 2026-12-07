# Laravel4j development guidelines

These guidelines apply throughout this repository. Laravel4j is an independent,
Java-first JVM framework inspired by Laravel. Use the [roadmap](ROADMAP.md) for
planned capabilities and the [contributor guide](docs/development.md) for setup
and CI-equivalent commands.

## Repository map

| Area | Responsibility |
| --- | --- |
| `core/` | Embedded Jetty, virtual-thread request handling, routing, middleware, HTTP types, sessions, and validation. |
| `inertia/` | Inertia page responses, redirects, CSRF, flashed validation errors, and Vite asset loading. |
| `cli/` | Project generation and the source template for the standalone Tasks application. |
| `docs/` | Application development and framework contribution guides. |

## Implementing changes

- Read the affected entry point and tests before editing. Keep changes scoped
  to the requested behavior and preserve public API and generated-app behavior
  that callers already rely on.
- Use Java 25 and the checked-in Maven wrapper. Follow nearby style and favor
  explicit route registration, constructor injection, and straightforward Java
  types. Reuse existing request, response, validation, and Inertia APIs.
- Within each Java type, declare public methods before protected,
  package-private, and private methods.
- Keep HTTP and session primitives in `core`, Inertia protocol behavior in
  `inertia`, and Tasks-specific database and UI code in the starter.
- Make application changes in [the bundled starter](cli/src/main/resources/starter/).
  Treat generated projects as verification copies. Update
  [the generator file list](cli/src/main/resources/starter.files) whenever
  template files are added, moved, or removed. Preserve the CLI substitutions
  for the app name and framework version.
- Update the starter's npm lockfile when its package dependencies change. Use
  a new Flyway migration for schema changes after an existing migration has run.

## Testing and verification

- Use JUnit Jupiter to run Java tests and AssertJ for assertions. Use
  Playwright's `expect` in browser tests.
- Label test setup, the action under test, and assertions with `// Given`,
  `// When`, and `// Then`. Keep one action in `When` where practical. Use
  separate tests or parameterized cases for independent behaviors. Keep
  dependent actions together when the sequence is the behavior under test.
- Run focused tests from the repository root with
  `./mvnw -pl core -am test` or `./mvnw -pl inertia -am test`.
  Run `./mvnw verify` for reactor-wide verification.
- For changes that affect the generated app, run `./mvnw install`, generate a
  fresh project outside the checkout, and verify it using the same local Maven
  repository. Use Node.js 24 with npm, a PostgreSQL 18 test database, and the
  generated project's `./mvnw verify -Pfeature-tests` and
  `npm run test:browser` commands. See the
  [end-to-end setup](docs/development.md#verify-a-fresh-generated-app).
- When troubleshooting CI, inspect the first failing step in
  [Verify](.github/workflows/verify.yml). Check the fix at the affected layer
  and report the checks that ran and any verification gaps.

## Working with the repository

- Check `git status` before editing and preserve work already in the checkout.
  Keep generated apps, build output, and real credentials out of version control.
- Update the relevant guide when public commands, configuration, or developer
  workflows change.
- Use Conventional Commits for commit subjects and pull request titles.
  Use a short, imperative subject in the form `type(scope): summary`, with the
  scope optional. Include the verification results in pull request descriptions.
