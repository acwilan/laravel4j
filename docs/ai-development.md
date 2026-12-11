# Laravel4j development guide

Laravel4j framework version: `{{FRAMEWORK_VERSION}}`

Generated projects receive this guide from the CLI build that set
`laravel4j.version` in their POM. In a framework checkout, this file is the
source template for the generated guide.

- Read the generated README for the app's layout, setup, and test commands.
  Check the installed Laravel4j version in `pom.xml` before using framework APIs.
- Register routes explicitly in the app's existing route setup. Use the
  framework's `Router`, `Request`, and `Response` types and pass dependencies
  through constructors. Follow the existing middleware and validation patterns.
- Run `./mvnw verify` from the project root. For the Tasks starters, use the
  README's PostgreSQL and browser test instructions for changes to HTTP or UI behavior.

## Build an AI feature

The `ai` starter includes `laravel4j-ai` at the same version as Laravel4j.
To use these APIs in another starter, add
`io.github.acwilan.laravel4j:laravel4j-ai` with version
`${laravel4j.version}` to its Maven dependencies.

- Depend on `ModelProvider` and select the implementation during application
  setup. Keep real provider credentials in application secret configuration.
- Use `FakeModelProvider` to queue a `ModelProvider.Generation` for each expected
  generation call and inspect `generationRequests()` to verify the request.
  Create a fresh fake for each independent test or demo request.
- Use `Agent` to run a turn with a `Conversation`. Reuse a conversation only
  within the same application-owned thread. Register tools explicitly and check
  authorization in each tool handler before accessing application data.
