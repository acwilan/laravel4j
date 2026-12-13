# Building a Laravel4j application

Start with the [README quickstart](../README.md#generate-and-run-an-app) to
generate and run the Tasks app. The examples below use the generated `demo`
project and its `example.tasks` Java package. See the published
[guides](https://acwilan.github.io/laravel4j-docs/), the
[samples catalog](https://github.com/acwilan/laravel4j-samples), and the
[Java API reference](https://acwilan.github.io/laravel4j-docs/api/) for the
searchable documentation, runnable examples, and class reference.

## Supported runtimes

| Component | Supported version | Used for |
| --- | --- | --- |
| Java | 25 | Running the launcher and application, and building with the project's Maven wrapper |
| Node.js | 24 with npm | Installing dependencies and building the starter's frontend assets |
| PostgreSQL | 18 | Running and testing the Tasks starter |

The packaged application serves its built frontend from the JAR. The starter's
browser tests use the Chromium version installed by its locked Playwright dependency.

## API stability and upgrades

Laravel4j is in developer preview while its version starts with `0`. Pin an
exact version and check the [release notes](https://github.com/acwilan/laravel4j/releases)
before upgrading, since preview releases can change documented APIs. From `1.0.0`,
Laravel4j follows [Semantic Versioning](https://semver.org/) for documented
framework APIs and CLI commands. Generated source files belong to your app.
Changes to later starter templates can be applied selectively to an existing app.

### Upgrade an existing preview app

1. Work on a branch and use a test database with representative application data.
   Review the target release notes for API, runtime, or migration changes.
2. In the app's `pom.xml`, set `<laravel4j.version>` to the target version, such
   as `0.1.0` when moving off `0.1.0-SNAPSHOT`. That property controls both the
   imported framework POM and the framework dependency. For a published release,
   Maven resolves them from Central. For a source checkout or a published
   snapshot, use the corresponding [local install](development.md#verify-a-fresh-generated-app)
   or [snapshot repository](development.md#verify-the-published-cli-and-starter).
3. Apply any release-specific source changes and add a new Flyway migration for
   any schema changes. Keep the application's source and previously applied
   migrations in place.
4. Build, migrate, and test against the same database. Confirm representative
   data still loads after restarting the app.

```sh
./mvnw package
java -jar target/demo.jar migrate
./mvnw verify -Pfeature-tests
npx playwright install chromium
npm run test:browser
```

The launcher generates new apps. To adopt a change from a later starter, generate
a scratch app with the new launcher and compare the relevant files with your app.

## Concurrent tasks and child processes

Use `io.github.acwilan.laravel4j.core.Concurrency` for independent application
tasks. The parallelism limit applies to one call, and the timeout covers the
whole batch. Results follow the input order, and each task sees the caller's
`ExecutionContext`.

```java
List<Callable<String>> tasks = List.of(() -> loadProfile(), () -> loadSettings());
List<String> results = Concurrency.run(tasks, 2, Duration.ofSeconds(5));
```

A task failure surfaces as an `ExecutionException` with the original cause.
A batch timeout throws `TimeoutException`. Failure, timeout, and caller
interruption cancel unfinished tasks. Tasks should respond to interruption and
release resources in `finally` blocks. A cancelled batch can return before
those blocks finish.

Use `io.github.acwilan.laravel4j.core.Processes` to run an external program.
Pass the executable and each argument as separate strings. The child receives
closed stdin and inherits the application's environment and working directory.

```java
var result = Processes.run(List.of("git", "status", "--short"), Duration.ofSeconds(5));
if (result.successful()) {
    System.out.print(result.stdout());
} else {
    System.err.println("Exit code " + result.exitCode() + " " + result.stderr());
}
```

The result includes the exit code even when it is nonzero. Standard output and
standard error are captured separately in temporary files and read as UTF-8
strings. Use this helper for commands with manageable output. A timeout or
caller interruption forcibly stops the directly launched child and waits for
its exit. Commands that launch their own subprocesses manage those descendants.

## Sessions

Applications use in-memory sessions by default. Sessions track clients by an
HTTP-only, SameSite=Lax cookie and expire after 30 minutes of inactivity.

To share sessions across instances, give each instance a PostgreSQL
`javax.sql.DataSource` pointing at the same database and schema. Include the
PostgreSQL JDBC driver in the application. Jetty creates its `JettySessions`
table and indexes at startup, so the database role needs schema creation
privileges for initial setup. Use a separate schema or database for each
independent application and restrict writes to trusted application roles.
Session attributes and their contents must be Java-serializable and compatible
across instances. The application owns the data source and closes it after
the server stops.

```java
var sessions = SessionStore.postgres(dataSource);
var app = Application.start(host, port, providers, sessions);
```

The same overload accepts a `Router` in place of providers. Jetty saves
session changes in PostgreSQL and evicts idle local copies at request exit.
Concurrent requests on different instances can overwrite each other's
attribute changes.

After verifying credentials, call `request.renewSessionId()`, then store the
authenticated user ID with `request.session().put("userId", userId)`. Renewal
keeps session attributes, including the Inertia CSRF token. On logout, call
`request.existingSession().ifPresent(Session::invalidate)` to discard all
attributes and revoke the cookie's session ID. The next Inertia page issues a
fresh token. Unsafe requests must send the active session's token in
`X-CSRF-Token`.

## Session authentication

Apply the SQL from the core JAR resource
`io/github/acwilan/laravel4j/core/session-auth.sql` in an application migration.
Construct `new SessionAuth(dataSource)` with the PostgreSQL data source. To share
authenticated sessions, configure `SessionStore.postgres(dataSource)` on each
application instance.

Register sign-up, sign-in, and sign-out as POST routes inside the Inertia
middleware group. Submit the active `X-CSRF-Token` on each request.

- Validate registration fields and password policy in the route before calling
  `auth.register(request, email, password)`. The service strips surrounding
  whitespace and lowercases email addresses. An empty result means the email
  already exists. A successful registration signs the user in.
- Call `auth.signIn(request, email, password)` and show a generic credential error
  on an empty result. Successful registration and sign-in rotate the session ID.
- Call `auth.signOut(request)` and redirect to a public page. The next Inertia
  page supplies a fresh CSRF token.

Nest guarded routes inside the middleware group with
`routes.group("/account", auth.requireUser(guest), account -> { ... })`.
The `guest` handler can return a redirect to the sign-in page or a 401 response.
Use `auth.currentUser(request)` to read the current account ID and email. A guest
lookup returns empty without creating a session.

### Account recovery and email verification

For an existing account table, apply the starter's
`V3__add_account_recovery.sql` as a new application migration before upgrading
`SessionAuth`. New applications using the core schema already have these columns
and the link table.

`AccountLinks` uses the same PostgreSQL data source as `SessionAuth`. Issue a
link with `issuePasswordReset(email)` or `issueEmailVerification(user)` and send
the returned token using a trusted public origin. The Tasks starter places tokens
in URL fragments and submits them in CSRF-protected POST bodies after confirmation.
Store only token digests if implementing custom persistence, and keep the original
tokens out of application logs.

`resetPassword(token, password)` consumes the link, updates the credential, and
revokes the account's sign-ins. `verifyEmail(token)` consumes a verification link
and marks the address verified. Both return false for expired or already redeemed
links. Read the account's current state with `emailVerified(user)`.

## API tokens and provider sign-in

Apply `io/github/acwilan/laravel4j/core/api-auth.sql` from the core JAR as a
new application migration after the session-authentication tables. Use the
same PostgreSQL data source for `SessionAuth`, `ApiTokens`, and `OAuthSignIn`.

### Scoped API tokens

Call `tokens.issue(user, scopes)` after authenticating the issuing account
and checking which scopes it may grant. Protect browser-based issuance and
revocation routes with CSRF. Return the token ID and secret once over HTTPS
with `Cache-Control: no-store`. The database stores a SHA-256 digest of the
secret. Keep bearer credentials out of URLs and logs.

Clients send `Authorization: Bearer <secret>`. Protect each route by passing
its required scopes to `requireScopes`. The wrapper returns 401 for missing or
invalid credentials and 403 when any required scope is missing. Use the token's
user with your authorization policies to check access to individual resources.

```java
var tokens = new ApiTokens(dataSource);
router.get("/api/account", tokens.requireScopes(Set.of("account:read"),
        (request, principal) -> Response.json(200, principal.user())));
```

Revoke a token by calling `tokens.revoke(currentUser, tokenId)` from the
owner's account. Revocation takes effect on the next authentication check
across instances. Tokens remain valid until revoked or their account is
deleted. Session sign-out and password reset affect browser sessions
independently of API tokens.

### OAuth provider sign-in

Register a GitHub OAuth App with an exact HTTPS callback URL such as
`https://app.example.com/oauth/github/callback`. Supply its client ID and
secret from server-side configuration. Use a stable provider key and a
dedicated callback route for each additional provider. Implement
`OAuthSignIn.Provider` with an OAuth client library that supports the
authorization code flow with S256 PKCE. Return the stable provider account
ID from the authenticated provider response.

```java
var github = new GitHubOAuthProvider(clientId, clientSecret, callbackUrl);
var oauth = new OAuthSignIn(dataSource, auth, Map.of("github", github));

router.get("/oauth/github", request -> oauth.beginSignIn(request, "github"));
router.group("/", inertia.middleware(), routes -> {
    routes.post("/account/link/github", request -> {
        var redirect = oauth.beginLink(request, "github");
        return Response.empty(409)
                .withHeader("X-Inertia-Location", redirect.headers().get("Location"))
                .withHeader("Cache-Control", "no-store");
    });
});
router.get("/oauth/github/callback", request -> {
    var result = oauth.complete(request, "github");
    return Response.redirect(result == OAuthSignIn.Result.LINKED ? "/account" : "/")
            .withHeader("Cache-Control", "no-store")
            .withHeader("Referrer-Policy", "no-referrer");
});
```

Ask users to sign in locally and explicitly choose **Link GitHub** in account
settings. Use a regular browser navigation for guest sign-in and an Inertia
POST with the app's CSRF token for linking. The 409 response tells the Inertia
client to navigate to the provider. The link callback requires the
same signed-in account and browser session. A provider account can belong to
only one local account, and each local account can link one identity per
provider. A guest can sign in through an existing link. An unlinked identity
receives 403 even if its provider email matches a local account. Successful
provider sign-in rotates the session ID.

Each attempt expires after ten minutes and is bound to the initiating session,
provider, and account context. Only the latest attempt for that session and
provider is valid. The callback consumes the state before contacting the
provider. Restart the flow after a denied or failed exchange. Keep callback
query strings, client secrets, and provider tokens out of logs, including
reverse-proxy logs. Schedule periodic cleanup with
`DELETE FROM laravel4j_oauth_attempts WHERE expires_at <= clock_timestamp()`.

### Full OAuth authorization servers

When third-party clients need delegated access, consent, or refresh tokens,
run an established authorization server such as Keycloak alongside Laravel4j.
Register clients and define scopes and audiences there. In Laravel4j, put a
resource-server middleware in front of the delegated API routes. Use an
established verifier to validate signed access tokens against the issuer's
configured keys, allowed algorithms, issuer, audience, and time claims. For
opaque access tokens, use authenticated introspection against the configured
issuer and require an active token for your API. Map the verified issuer and
subject to an application account, then apply scopes and application policies.
The authorization server owns token issuance, consent, rotation, and revocation.
See [Keycloak's OpenID Connect integration guide](https://www.keycloak.org/securing-apps/oidc-layers)
for discovery, key, and introspection endpoints.

The corresponding Laravel 13 workflows are described in
[Authentication](https://laravel.com/php/docs/13.x/authentication),
[Sanctum](https://laravel.com/php/docs/13.x/sanctum),
[Socialite](https://laravel.com/php/docs/13.x/socialite), and
[Passport](https://laravel.com/php/docs/13.x/passport).

## Authorization policies

Create an `Authorization<User, Ability>` registry during startup and register a
policy for each resource class. Inject the registry into the route handlers that
load those resources. Policies receive the current user, the requested ability,
and the loaded resource.

```java
var authorization = new Authorization<SessionAuth.User, TaskAbility>();
authorization.register(OwnedTask.class, new TaskPolicy());
```

Call `authorization.allows(auth.currentUser(request), ability, resource)` before
rendering a resource, validating mutation input, or writing changes. The
registry denies guests and resolves policies by the resource's exact class.

The Tasks starter scopes lists to the signed-in account and records that
account as the owner on creation. Its task policy checks ownership for edit
reads, updates, and deletes. Denied requests for a task return 404, the same
response as a missing task. Tasks created before the ownership migration keep
their data with a null owner. After running the packaged app's `migrate`
command, have the intended owners register. Use your database console to list
unowned rows with `SELECT id, title FROM tasks WHERE owner_id IS NULL`, then
assign each selected task by UUID and account email.

```sh
java -jar target/demo.jar assign-task 01234567-89ab-cdef-0123-456789abcdef owner@example.test
```

Use the same database settings as for migration. The command assigns only
unowned tasks to existing accounts. Refresh the owner's task list to see the
assigned row.

## Password hashing and application encryption

Both APIs are in `io.github.acwilan.laravel4j.core`. When setting a password,
store the string returned by `PasswordHasher.hash(password)` in a text column.
At sign-in, call `PasswordHasher.verify(candidate, storedHash)`. Both password
arguments are `char[]`. Clear caller-owned arrays after use. Each hash includes
a random 16-byte salt and the PBKDF2-HMAC-SHA256 work factor (600,000 iterations).

For application values that must be recovered, construct an encrypter at startup.

```java
var encrypter = Encrypter.from(Environment.system());
String storedToken = encrypter.encrypt(serviceToken);
String serviceTokenForRequest = encrypter.decrypt(storedToken);
```

Provision `APP_KEY` as 32 cryptographically random bytes encoded with standard
Base64. Use a secret manager to generate or import the key and inject it into
every instance of the application. Use distinct keys per environment. Restrict
access to key backups and keep keys, passwords, and decrypted values out of
source control, logs, and command-line arguments.

Encryption uses AES-256-GCM with a fresh 12-byte nonce and a 128-bit tag.
Decryption throws `IllegalArgumentException` if the value is malformed or no
configured key authenticates it. Missing or invalid key settings fail during
construction and identify the environment variable.

To rotate keys during a rolling deployment, first add the incoming key to
`APP_PREVIOUS_KEYS` on all instances. This optional comma-separated list
enables decryption with additional keys. Once every instance can read either
key, promote the incoming key to `APP_KEY` and move the former active key into
`APP_PREVIOUS_KEYS`. New writes use only the active key. Re-encrypt stored
values before retiring the former key and account for backups that still need it.

## Find the application code

| File in the generated app | Purpose |
| --- | --- |
| `src/main/java/example/tasks/Main.java` and `Settings.java` | Read typed environment settings and choose the command and providers. |
| `src/main/java/example/tasks/DatabaseProvider.java` and `WebProvider.java` | Create services, mount Vite assets, and wire routes. |
| `src/main/java/example/tasks/AccountRoutes.java` | Handles sign-in, registration, account recovery, and email verification. |
| `src/main/java/example/tasks/TaskRoutes.java` and `TaskPolicy.java` | Handle task requests and enforce ownership at the route boundary. |
| `src/main/java/example/tasks/TaskInput.java` and `Task.java` | Define form input and stored task data as Java records. |
| `src/main/java/example/tasks/Tasks.java` | Queries PostgreSQL through jOOQ and maps results to task records. |
| `src/main/resources/db/migration/` | Holds versioned Flyway SQL migrations. |
| `frontend/appOptions.ts` and `frontend/pages/` | Resolve Inertia component names and render React pages. |

## Configure the application and start providers

Use `Environment.system()` in the entry point and pass an `Environment` backed
by a map in tests. Parse values into your own Java types in a settings class.
`getOrDefault` applies a default when a variable is absent. `required` reports
an absent or blank value. Both methods report conversion failures by variable
name and omit the input and parser exception from the diagnostic.

```java
int port = environment.getOrDefault("HTTP_PORT", "8080", Integer::parseInt);
String token = environment.required("APP_TOKEN", Function.identity());
```

Pass an ordered list of fresh `ServiceProvider` instances to `Application.start`.
The application calls `register()` on every provider in list order, then calls
`boot(Router)` in the same order before Jetty starts accepting requests. Create
owned services during registration and wire routes to them during boot. Pass
dependencies through constructors. In the starter, `DatabaseProvider` registers
the Tasks repository and session authentication. `WebProvider` injects them into
`TaskRoutes` along with the Inertia adapter, validator, and authorization registry.

Release owned resources in `close()`, including resources acquired during a
registration that fails partway through. The application closes providers in
reverse order when startup fails or when the application shuts down. For a
standalone router, use `Application.start(host, port, router)`.

### Generate the AI starter

Run `java -jar laravel4j-cli.jar new demo-ai --starter ai` with the packaged CLI.
From `demo-ai`, run `./mvnw verify` and then `java -jar target/demo-ai.jar`.
Request `curl http://127.0.0.1:8080/api/demo` to run one agent turn. The
response includes the sample prompt and the scripted reply. The example
uses a fresh conversation and fake provider for each request and requires
no provider credentials.

Generated apps include `AGENTS.md` and a copy of the
[AI development guide](ai-development.md) from the CLI build that generated
the app. When upgrading, regenerate a reference app with the new CLI to get
the matching guidance and carry over relevant changes.

### Add an AI provider

Add the optional AI module to your application's Maven dependencies.

```xml
<dependency>
    <groupId>io.github.acwilan.laravel4j</groupId>
    <artifactId>laravel4j-ai</artifactId>
    <version>${laravel4j.version}</version>
</dependency>
```

Construct an `OpenAiModelProvider` only in applications configured to call OpenAI.
Supply the API key through your application's secret configuration. Pass explicit
model IDs for each operation.

```java
import io.github.acwilan.laravel4j.ai.ModelProvider;
import io.github.acwilan.laravel4j.ai.ModelProvider.GenerationRequest;
import io.github.acwilan.laravel4j.ai.OpenAiModelProvider;

ModelProvider provider = new OpenAiModelProvider(System.getenv("OPENAI_API_KEY"));
var request = new GenerationRequest("gpt-4.1-mini", "Summarize the purpose of a task queue.");
var answer = provider.generate(request);
System.out.println(answer.text());
```

| Capability | OpenAI adapter | Scripted fake |
| --- | --- | --- |
| Generation and streaming | Chat Completions, with text chunks from `stream` | Queued completions or ordered text chunks |
| Structured output | JSON Schema on `generate` with a compatible chat model | Queued text, which can contain JSON |
| Tools | Function declarations, returned tool calls, and tool results in conversation history | Queued tool calls and recorded requests |
| Text embeddings | Float vectors returned in input order | Queued vectors |
| Image input | HTTPS or data URLs on user messages with a vision-capable model | Images captured in the recorded request |
| Image generation | One base64-encoded PNG with a GPT Image model | Queued media type and base64 payload |

`capabilities()` describes operations exposed by the adapter. Check the selected
model for supported inputs and features. The current adapters expose text and
images. Audio, video, and documents are outside their supported media types.
`stream` accepts text-generation requests, including supported image input.
Use `generate` for tool declarations and structured output. Pass a JSON Schema
object through `ModelProvider.Schema`. The OpenAI adapter checks returned JSON
syntax and requests the provider's strict schema mode.

To orchestrate tool calls and continue a conversation across prompts, use the
agent API below. Lower-level callers of `generate` can implement their own loop
by adding each assistant `Generation` and its corresponding `ToolResult`
messages to the next request in order.

Use try-with-resources to close the stream after reading or on an early exit.
`next()` blocks for the next text chunk and returns an empty `Optional` at
completion or after the stream closes. Closing the OpenAI stream releases the
HTTP response body and requests local cancellation. OpenAI may already have
processed tokens, so early close carries no guarantee about remote execution or
billing. Closing the fake discards access to its unread chunks. Interrupting
a call while it is waiting in the JDK HTTP client propagates
`InterruptedException`; the client attempts to cancel that exchange.
A truncated OpenAI stream raises `IOException`.

```java
try (var stream = provider.stream(request)) {
    for (var chunk = stream.next(); chunk.isPresent(); chunk = stream.next()) {
        System.out.print(chunk.orElseThrow());
    }
}
```

### Run a conversational agent

Create a `Conversation` for each application-owned thread and reuse it across
turns. Its in-memory transcript keeps user messages, assistant generations, and
tool results in order. Use `history()` to take an immutable snapshot, and pass
stored messages in the same order to the constructor when restoring a thread.
The application owns persistence and access to the transcript. Calls to `run`
on the same conversation execute one turn at a time.

Register the tools that the current application context permits when constructing
the agent. Each registration pairs a provider-facing JSON Schema with a Java
handler. The agent checks that model arguments are a JSON object. The handler
validates individual fields and applies any authorization required by the
operation.

```java
import io.github.acwilan.laravel4j.ai.Agent;
import io.github.acwilan.laravel4j.ai.Conversation;
import io.github.acwilan.laravel4j.ai.ModelProvider.*;
import java.util.List;
import java.util.Map;

var count = new Agent.RegisteredTool<>(
        new Tool("sample_count", "Return the count in a sample dataset",
                "{\"type\":\"object\",\"additionalProperties\":false}"),
        arguments -> Map.of("count", 3));

var agent = new Agent(provider, "gpt-4.1-mini", List.of(count), 3);
var conversation = new Conversation(List.of(new SystemMessage("Answer about the sample dataset.")));
var first = agent.run(conversation, new UserMessage("How many items are there?"));
var followUp = agent.run(conversation, new UserMessage("Summarize the result in one sentence."));
```

The step limit counts provider requests per turn, including the first prompt.
When the final step asks for tools, the agent records a `step_limit` result for
each call and returns `STEP_LIMIT`. Tool results use JSON with a typed `value`
on success or a fixed `error` code on failure. Unknown tools, malformed JSON
arguments, and handler failures produce safe results that the next model step
can use. Provider failures return `PROVIDER_FAILED` with generic text and retain
any steps already recorded. Interruption propagates to the caller, and tool
effects that already occurred remain the application's responsibility.

To test a turn, enqueue assistant tool calls and answers in `FakeModelProvider`,
register synthetic handlers, and assert the recorded requests and transcript.

### Send mail and notifications

Add the `io.github.acwilan.laravel4j:laravel4j-messaging` dependency at the
framework version. Inject a `MailTransport` for direct delivery of a plain-text
`MailMessage`. The Tasks starter uses `SmtpTransport` with the existing
`SMTP_HOST`, `SMTP_PORT`, `MAIL_FROM`, `SMTP_STARTTLS`, `SMTP_USERNAME`, and
`SMTP_PASSWORD` settings. Applications can start without configuring a relay.
The starter defaults to a local relay at `127.0.0.1:1025` for development.

A `Notification` describes one delivery to a recipient on a named channel.
Create a `Notifications` instance with a map from channel names to
`NotificationSender` implementations. The built-in mail adapter forwards to
your transport.

```java
var notifications = new Notifications(Map.of("mail", Notifications.mail(transport)));
var notice = new Notification("mail", "owner@example.test", "Report ready", "Open your reports page.");
notifications.send(notice); // Immediate delivery
```

For background delivery, submit the same notice with
`new QueuedNotifications(queue).dispatch(notice, 3, Duration.ofSeconds(30))`.
Register `QueuedNotifications.handler(notifications)` under
`QueuedNotifications.JOB_TYPE` in the worker's handler map. The starter
registers the `mail` channel in `queue:work`. Channel and transport exceptions
follow the queue's retry policy and appear in `queue:failed` after the final
attempt. The queue provides at-least-once delivery, so a retry can send a
duplicate if the worker stops after delivery. The queued payload and failed-job
record contain the recipient and message text. Keep credentials and account
recovery links out of queued notification payloads. The starter delivers
account recovery and verification mail through its existing background executor.

Tests can inject `MailFake` and assert on `messages()` to check the mail content,
or inject `NotificationFake` as the sender and assert on `deliveries()` to check
the notification before channel delivery. Both fakes capture deliveries in
memory and require no external service.

### Render server-side HTML

The starter's `/about` route renders a FreeMarker template from
`src/main/resources/views`. Create one `Views` instance with your application
class loader and the same `ViteAssets` instance used to mount the asset route.

```java
var views = new Views(WebProvider.class.getClassLoader(), "views", assets);
router.get("/about", request -> views.render("about.ftlh", Map.of("title", "About Tasks")));
```

Import a layout macro with `<#import "layout.ftlh" as layout>` and call it with
`<@layout.page title=title>…</@layout.page>`. In the layout, `<#nested>`
renders that page content and `<#include "footer.ftlh">` renders the shared
partial. FreeMarker escapes interpolated values in HTML text and quoted
attributes. Keep the template names and sources application-controlled.

Use `${viteAsset('frontend/about.css')}` in a stylesheet link to resolve the
hashed URL from the packaged Vite manifest. Java code can call
`assets.url("frontend/about.css")` for the same URL. The key must appear in the
build manifest. For example, the starter lists `frontend/about.css` as a Vite
input. A missing key fails rendering with an error identifying that key.

Rebuild with `./mvnw package` after changing templates or Vite inputs. The
Tasks routes continue to use Inertia for their React pages.

### Load a package extension

A library can expose a public class implementing
`io.github.acwilan.laravel4j.core.ServiceProvider`. Declare a dependency on
`laravel4j-core` in the library and on the library in the consuming app's
POM. Construct the provider with its configuration and dependencies, then
add the instance to the provider list in the app entry point. Use public
framework types such as `Router` at this boundary and constructor arguments
for application-owned dependencies.

The starter includes [GreetingProvider](../cli/src/main/resources/starter/src/main/java/example/tasks/extension/GreetingProvider.java)
in a separate package and registers it explicitly in `Main`. It mounts
`GET /extensions/greeting` during `boot`. Run the app and request the endpoint
to see the extension in use.

The command and provider conventions draw on Laravel's
[Artisan](https://laravel.com/php/docs/13.x/artisan#stub-customization),
[package development](https://laravel.com/php/docs/13.x/packages#service-providers),
[service providers](https://laravel.com/php/docs/13.x/providers), and
[contracts](https://laravel.com/php/docs/13.x/contracts) documentation.

## Dispatch application events

Create one `EventBus` during application setup and inject it into services
that publish events. Register listeners explicitly during setup or provider
boot. Use a record or another Java type for each event.

```java
record ReportCreated(long reportId) {}

var events = new EventBus();
events.listen(ReportCreated.class, event -> audit.recordReport(event.reportId()));

// In a handler or service with the bus injected
events.dispatch(new ReportCreated(reportId));
```

Dispatch calls listeners for the event's exact runtime class in registration
order on the caller's thread. Each dispatch uses a snapshot of that class's
listeners. The first listener failure propagates to the caller and ends that
dispatch. Listeners shared by concurrent requests or jobs must be thread-safe.

## Broadcast application events to browsers

Add Jetty’s WebSocket server dependency when an application needs live updates.
Use the same Jetty version as the installed Laravel4j release.

```xml
<dependency>
    <groupId>org.eclipse.jetty.ee11.websocket</groupId>
    <artifactId>jetty-ee11-websocket-jetty-server</artifactId>
    <version>12.1.15</version>
</dependency>
```

Register the transport on the application's router or in a service provider's
`boot(router)` method. Public channels accept guests. Private and presence
channels resolve the current user from the upgrade request and check the
application's authorization policy for the selected channel. This example
delegates to an existing report policy.

```java
record ReportUpdated(long reportId, String status) {}

// Use the application's existing Authorization<SessionAuth.User, Ability>.
authorization.register(Broadcasting.Channel.class, (user, ability, channel) ->
        ability == Ability.VIEW && reports.byChannelName(channel.name())
                .filter(report -> authorization.allows(Optional.of(user), ability, report))
                .isPresent());

var broadcasting = new Broadcasting<>(
        Set.of("https://app.example.com"), auth::currentUser,
        authorization, Ability.VIEW,
        user -> new Broadcasting.Member(Long.toString(user.id()), Map.of()));

broadcasting.listen(events, ReportUpdated.class, "report.updated",
        event -> new Broadcasting.Channel(Broadcasting.Kind.PRIVATE, "reports." + event.reportId()),
        event -> Map.of("id", event.reportId(), "status", event.status()));
router.broadcasting(broadcasting);
```

Dispatch the event through the same `EventBus` once the underlying change is
committed. Each broadcast uses the event name and payload projection you
registered. Keep payloads and presence profiles limited to fields intended for
everyone on the selected channel.

Open one WebSocket per subscription. Use the same host as the app to send its
session cookie, and configure the page's exact origin, including its scheme and
any non-default port. A missing or disallowed origin, a guest on a protected
channel, or a denied policy ends the handshake with HTTP 403.

```js
const url = new URL('/broadcasting', window.location.href);
url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
url.search = new URLSearchParams({ kind: 'private', channel: 'reports.42' });
const socket = new WebSocket(url);
socket.addEventListener('message', ({ data }) => {
  const message = JSON.parse(data);
  if (message.type === 'event' && message.event === 'report.updated') {
    updateReport(message.data);
  }
});
```

Use `kind=public`, `kind=private`, or `kind=presence`. Channel names are
case-sensitive, and the three kinds have separate subscriber lists. The server
sends a `subscribed` message when the connection is ready. On a presence channel
it then sends a `presence` message with a `members` array of `{id, data}` records
and sends a fresh roster on connection changes. Open tabs sharing an ID appear
as one member until the last connection closes. Close the socket on
unsubscribe or sign-out. Policies are evaluated on each connection, so clients
reconnect to establish a new subscription.

The Jetty transport uses application-local state and this native browser
WebSocket protocol. Each running JVM delivers its own events and maintains its
own presence roster. See Laravel's [Broadcasting](https://laravel.com/php/docs/13.x/broadcasting)
and [Reverb](https://laravel.com/php/docs/13.x/reverb) documentation for the
corresponding PHP concepts.

## Carry context from a request into a job

Each HTTP request starts with an empty `ExecutionContext`. Bind metadata around
the downstream handler in middleware. The handler, services, and synchronous
event listeners can read it with `ExecutionContext.current()`.

```java
Middleware trace = (request, next) ->
        ExecutionContext.current().with("traceId", UUID.randomUUID().toString())
                .call(() -> next.handle(request));
```

Contexts contain immutable string metadata. `with` creates a new snapshot,
and `call` restores the previous context when the operation returns or throws.
Capture the current snapshot when submitting work to an executor. Wrap each job
to bind its own snapshot on the worker thread.

```java
var snapshot = ExecutionContext.current();
executor.execute(snapshot.wrap(() -> reports.generate(reportId)));
```

The worker's previous context is restored after the job returns or throws.
For a job that starts independently, use `ExecutionContext.empty()` as the
starting snapshot.

These APIs draw on Laravel's explicit listener registration and its context
transfer between requests and jobs.
[Laravel Events](https://laravel.com/php/docs/13.x/events#manually-registering-events)
[Laravel Context](https://laravel.com/php/docs/13.x/context#how-it-works)

## Add a JSON route

Declare a DTO in `TaskRoutes` with the fields you want clients to receive.
Import `io.github.acwilan.laravel4j.core.JsonResource` and define the mapping
from the repository's list projection to that DTO.

```java
record TaskResponse(UUID id, String title, boolean completed) {}

private static final JsonResource<Tasks.ListedTask, TaskResponse> TASK_RESOURCE =
        task -> new TaskResponse(task.id(), task.title(), task.completed());
```

Add this route inside `TaskRoutes.register`. Use the session account to scope
the JSON list according to the same rules as the task index.

```java
router.get("/api/tasks", request -> {
    var user = auth.currentUser(request)
            .orElseThrow(() -> new HttpException(401, "Sign in required"));
    var page = tasks.pageForOwner(user.id(), pageNumber(request));
    return TASK_RESOURCE.page(200, page.tasks(), page.number(), Tasks.PAGE_SIZE, page.hasNext())
            .withHeader("Cache-Control", "private, no-store");
});
```

Rebuild with `./mvnw package`, restart the application JAR, and visit
`http://127.0.0.1:8080/api/tasks?page=1` in your signed-in browser.

The paginated response contains a `data` array and a `meta` object with the
one-based `page`, configured `perPage`, and whether another page exists
(`hasNext`). An empty result uses `"data":[]` and still includes metadata.
Use `TASK_RESOURCE.response(status, task)` for a single DTO under `data`
or `TASK_RESOURCE.collection(status, tasks)` for an unpaginated `data` array.
`Response.json(status, body)` continues to serialize the supplied body directly.

Register method-specific routes with `get`, `post`, `patch`, `delete`, or
`on(method, path, handler)`. A path such as `/tasks/{id}/edit` exposes its ID
through `request.pathParam("id")`. Use `router.group(prefix, middleware, routes -> …)`
to apply a shared path prefix and middleware to related routes. Middleware can
call the next handler or return a response directly.

## Name routes and generate URLs

Give a route a unique name when other handlers need to link or redirect to it.
The name goes between the path and the handler. Inside a group, use the same
overloads. Generated URLs include every group prefix.

```java
router.get("/tasks/{id}", "tasks.show", request -> {
    long id = request.pathParam("id", Long::parseLong);
    return Response.json(200, Map.of("id", id));
});
String path = router.url("tasks.show", Map.of("id", 42)); // /tasks/42
```

`router.url(name)` works for routes without placeholders. Pass one map entry per
placeholder for other routes. The router converts the values to strings and
percent-encodes them as UTF-8 path segments. Unknown names, missing or extra
parameters, and empty or dot segments throw `IllegalArgumentException`.
Jetty's URI validation still applies to incoming requests, including its
rejection of encoded slashes.

Use `request.pathParam(name, parser)` when a handler needs a typed value. Pass a
parser such as `Long::parseLong` or `LocalDate::parse`. When the parser throws a
runtime exception or returns `null`, the application returns HTTP `400` with
`Invalid path parameter: <name>` as the response body. Use
`request.pathParam(name)` to read the decoded string.

## Register resource routes

Implement `ResourceController` and pass an instance along with the collection
path, name prefix, and member parameter. Register resources on the router or
inside a group to apply its prefix and middleware to every action.

```java
router.resource("/tasks", "tasks", "id", taskController);
String editPath = router.url("tasks.edit", Map.of("id", 42));
```

| Method | Path | Controller action and route name |
| --- | --- | --- |
| GET | `/tasks` | `index`, `tasks.index` |
| GET | `/tasks/create` | `create`, `tasks.create` |
| POST | `/tasks` | `store`, `tasks.store` |
| GET | `/tasks/{id}` | `show`, `tasks.show` |
| GET | `/tasks/{id}/edit` | `edit`, `tasks.edit` |
| PUT and PATCH | `/tasks/{id}` | `update`, `tasks.update` |
| DELETE | `/tasks/{id}` | `destroy`, `tasks.destroy` |

Route names are unique across the router. Resource actions participate in the
same duplicate method and path checks as explicit registrations. Literal paths
such as `/tasks/create` take precedence over parameterized paths.

## Read query parameters and request bodies

`request.query()` reads the URL query string. `request.form()` reads the fields
in an `application/x-www-form-urlencoded` or `multipart/form-data` body. Both
return immutable maps of field names to lists of values. Repeated values stay
in the order the client sent them, and blank values are empty strings. Query
parameters and URL-encoded form data use UTF-8, as do multipart text fields.

For a multipart form, `request.files()` groups uploads by field name in an
immutable map of lists. Each `UploadedFile` exposes `filename()`, optional
`contentType()`, `size()` in bytes, and a copy of its contents via `bytes()`.
The filename and media type come from the client. Use application-generated
names when saving uploads. A single multipart parse serves both `form()` and
`files()`.

| Input | Limit |
| --- | --- |
| Query string | 8,192 characters and 1,000 parameters |
| URL-encoded form | 1 MiB and 1,000 fields |
| Multipart form | 4 MiB total, 2 MiB per file, 128 parts, and 8 KiB of headers per part |
| JSON body | 1 MiB |

Each repeated value counts toward the field or parameter limit. Bodies are
bounded even without a `Content-Length` header. Malformed input receives
HTTP `400`, body and upload limits receive `413`, query limits receive `414`,
and an unsupported body media type receives `415`. Jetty also applies its HTTP
request limits before routing.

## Validate input for a JSON endpoint

Inject a shared `Validation` instance and call `validate(input)` after decoding
the input. It uses Jakarta Bean Validation annotations on the input type.
Valid input returns to the handler for normal processing.

```java
router.post("/api/tasks", request -> {
    TaskInput input = validation.validate(request.json(TaskInput.class));
    tasks.create(input);
    return Response.empty(201);
});
```

An invalid input returns HTTP `422` with `Content-Type: application/json`. The
`errors` object maps each Bean Validation property path to an array of messages.

```json
{
  "message": "The given data was invalid.",
  "errors": {
    "title": ["Enter a title."]
  }
}
```

## Localize requests and validation

Create a shared `Localization` with an application catalog base name, the
application class loader, a fallback locale, and the supported locales. Add its
middleware to the routes that need localization.

```java
var localization = new Localization("lang.messages", TaskInput.class.getClassLoader(),
        Locale.ENGLISH, List.of(Locale.forLanguageTag("es"), Locale.ENGLISH));

router.group("/api", localization.middleware(), routes -> {
    routes.get("/tasks/count", request -> Response.text(200,
            localization.translate("tasks.count", Map.of("count", 2))));
    routes.post("/tasks", request -> {
        TaskInput input = validation.validate(request.json(TaskInput.class));
        tasks.create(input);
        return Response.empty(201);
    });
});
```

The middleware selects a supported locale from `Accept-Language` using Java's
weighted language lookup. An absent, invalid, or unmatched header uses the
fallback locale. Use `localization.middleware(request -> preferredLocale)` to
look up an application preference, for example from the user's session. Return
`null` when the user has no preference. A supported preference takes precedence
over the header. `Localization.locale()` exposes the selection for the duration
of the request handler and downstream middleware.

For the catalog above, put UTF-8 properties files in
`src/main/resources/lang/`. Java bundle suffixes identify locales, for example
`messages_es.properties` or `messages_es_MX.properties`. For each key, lookup
tries the selected locale and its parent locales, then the configured fallback
and its parents, then the unsuffixed `messages.properties`. A missing
translation returns its key. Outside localized middleware, `translate` uses
the configured fallback.

Use named arguments and ICU MessageFormat patterns for translations. The
following example belongs in `messages_es.properties`.

```properties
tasks.count={count, plural, =0 {No hay tareas} one {# tarea} other {# tareas}}
task.title.required=Escribe un título.
task.title.size=El título debe tener al menos {min} caracteres.
validation.invalid=Revisa los datos ingresados.
```

ICU selects plural categories using the locale of the catalog entry it found.
Use `other` for the required default branch, and add categories such as `few`
and `many` where the language uses them.

The same request locale applies to `validation.validate(input)` and
`validation.errors(input)`. Hibernate Validator provides translations for its
built-in constraints. To supply an application message, use a catalog key as
the annotation's message, for example
`@NotBlank(message = "{task.title.required}")` or
`@Size(min = 3, message = "{task.title.size}")`. Validation entries support
Bean Validation placeholders such as `{min}`. The optional
`validation.invalid` entry supplies the JSON 422 summary. Validation outside
localized middleware continues to use the JVM locale and standard Bean
Validation messages.

## Render and submit an Inertia page

Register browser routes in a group using `inertia.middleware()`. Return
`inertia.render(request, "Tasks/Index", Map.of("tasks", tasks.all()))` from a
handler and register the same component name in the page map in
`frontend/appOptions.ts`. The first visit receives the HTML shell and bundled assets.
Subsequent Inertia visits receive a JSON page object.

For a form like the starter's task editor, follow the existing create handler.

1. Require a signed-in account or authorize access to the existing task.
2. Read the JSON body into a record with `request.json(TaskInput.class)`.
3. Call `validation.errors(input)` to get field messages from Jakarta Bean
   Validation annotations.
4. If validation fails, return `inertia.invalid(request, "/tasks/new", errors)`.
   The adapter returns a `303` redirect and flashes the errors for one page visit.
5. Save valid input through the repository, then return
   `inertia.redirect(request, "/tasks")`.

The browser sends the page's `csrfToken` prop in the `X-CSRF-Token` header when
submitting a protected mutation. The starter's `useForm` calls show how to send
the header and display field errors. A request with a missing or invalid token
receives `403`.

### Validate a task before submitting

Send the task JSON to `POST /tasks` or `PATCH /tasks/{id}` with
`X-Validate-Only: true` and the usual `X-CSRF-Token` header. Use a plain
`fetch` request with `Content-Type: application/json` for inline feedback.
The route checks the signed-in account or task ownership and applies the
same `TaskInput` normalization and validation rules as a save.

Valid input receives an empty `204`. Invalid input receives a JSON `422`
with a `message` and an `errors` object that maps field names to arrays of
messages. Validation-only requests skip the write and leave the job queue
untouched. Submit through the normal Inertia form to save the task.

### Reload and defer props

For a same-component visit, the official client can request a subset with
`router.reload({ only: ['taskCount'] })` or leave props out with `except`.
If both are present, exclusions apply after inclusions. Use dotted paths to
select or exclude keys inside map-valued props. A request that resolves to a
different component receives the full page. Every page response includes
`csrfToken` and `errors`.

Use `Inertia.lazy(() -> loadTasks())` as a top-level prop value to evaluate
the supplier only when that prop is returned. Use
`Inertia.defer(() -> countTasks())` to omit a prop on the full visit and let the
client request it after the page loads. Deferred props share the `default`
group unless you name a group with `Inertia.defer("sidebar", supplier)`. The
client issues one partial request per group. The starter uses React's
`<Deferred>` component to display a loading message until `taskCount` arrives.

### Enable server-side rendering

The generated app renders Inertia pages in the browser by default. To render
the initial HTML on the server, build the SSR bundle using Node.js 24 and start
the renderer in a separate process:

```sh
npm ci
npm run build:ssr
node target/ssr/ssr.js
```

Point the packaged app at the renderer:

```sh
INERTIA_SSR_ENDPOINT=http://127.0.0.1:13714/render java -jar target/demo.jar
```

The adapter posts the page object as JSON to the configured endpoint on HTML
visits. The renderer's `head` and `body` supply the rendered markup, and the
official React client hydrates it. Keep the renderer on a trusted private
interface because it receives page props and returns HTML inserted into the
document. Deploy its bundle alongside the matching browser assets.

If the renderer is unavailable, times out, or returns an invalid response, the
adapter logs a warning and returns the same HTML shell it uses when SSR is
disabled. The browser mounts React from the embedded page object and fetches
deferred props as usual. The renderer request has a two-second timeout.
Inertia JSON visits are served directly by the Java adapter.

<a id="queue-background-jobs-in-postgresql"></a>

## Add full-text search

Use `SearchIndex` from `laravel4j-database` to maintain a search projection and
retrieve ranked record IDs. Build each `SearchIndex.Document` from the database
record's stable ID and the text you want users to find. IDs support ASCII
letters, digits, hyphens, and underscores. `upsert` replaces the indexed text
for that ID, and `delete` can be called repeatedly for the same ID.

Choose an adapter when wiring your application.

- **PostgreSQL.** Copy the
  [search schema](../database/src/main/resources/io/github/acwilan/laravel4j/database/search/postgres.sql)
  into a new Flyway migration. Construct `new PostgresSearchIndex(database.sql(), "articles")`.
  It uses PostgreSQL English full-text search and a GIN index. For immediate
  consistency, construct it with the transaction's `DSLContext` and write the
  source record and projection in the same transaction.
- **Meilisearch.** Provision an index with `id` as its primary key and configure
  `text` as its searchable attribute. Construct
  `new MeilisearchIndex(httpClient, baseUri, "articles", apiKey, Duration.ofSeconds(5))`.
  Set the base URI and API key through your application environment. The key
  needs access to search, write and delete documents, and read tasks for the
  index. Use HTTPS for a remote service. The adapter waits for mutation tasks
  to finish and surfaces failed, canceled, or timed-out tasks to the caller.
  Meilisearch caps how many hits can be paged through using the index's
  `pagination.maxTotalHits` setting.

Call `index.search(query, page, size)` with a one-based page number and a size
between 1 and 100. A blank query browses the index. Use `Page.hasNext()` to
offer the next page. For each hit, load the current record from the source
database, authorize access, and preserve the order of the remaining IDs.
Deleted or inaccessible records can make the displayed page shorter. Index
only the fields the chosen search service is allowed to store.

For background updates, register an indexing job using your application's
record lookup.

```java
var handlers = Map.of("article.index", IndexingJob.handler(index, articles::searchDocument));
```

Here, `articles.searchDocument(id)` returns an `Optional<SearchIndex.Document>`.
The worker reloads the record on every attempt and removes the document when
the record is absent. Dispatch the record ID as the job payload. With
PostgreSQL, dispatch through `new PostgresQueue(transaction)` in the same
transaction as the source insert, update, or delete so the job becomes visible
only after commit. For other queue backends, publish after commit from a
durable outbox if losing a search update is unacceptable. Dispatch IDs for
existing records when first populating an index.

Serialize indexing jobs for the same document, for example by using one
worker for an indexing queue, so a later attempt cannot be overwritten by an
older read. Set the queue lease above the indexing timeout plus the time
needed to load the record. Use the queue's failure inspection and retry
commands when a job exhausts its attempts.

See Laravel's [Search](https://laravel.com/php/docs/13.x/search) and
[Scout](https://laravel.com/php/docs/13.x/scout) guides for the corresponding
database and external search engine workflows.

## Queue background jobs

The starter defaults to PostgreSQL. Run the packaged `migrate` command to
apply the queue migrations. If your app was generated before queue operations
were added, copy the SQL from `V6__add_queue_operations.sql` into your next
Flyway migration. Apply V5 first if your app has no queue tables. Drain older
workers before applying the queue upgrade and start the upgraded workers
afterward.

Dispatch through `QueueBackend` with a stable job type, a text payload, a
maximum number of attempts, and a fixed retry delay. PostgreSQL dispatch can
use the transaction's context to commit or roll back dispatch together with
application writes.

```java
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import java.time.Duration;

// In server-side code, after authorizing the action and obtaining the task ID:
database.transaction(transaction -> {
    new PostgresQueue(transaction).dispatch("task.complete", taskId.toString(),
            3, Duration.ofSeconds(30));
});
```

Set `QUEUE_BACKEND` to select the backend used by the starter's queue
commands. Construct the same adapter in your producer with the same connection
settings. The starter registers `task.complete`, which marks a task complete by
UUID and still uses the application's PostgreSQL database with any backend.
Register your own handlers in the map passed to `QueueWorker` in `Main`. The
handler receives the job UUID, type, payload, and current attempt number.

| Backend | Adapter and settings |
| --- | --- |
| `postgres` | `PostgresQueue` in `laravel4j-database`. Uses `DB_URL`, `DB_USER`, and `DB_PASSWORD` like `migrate`. |
| `redis` | `RedisQueue` in `laravel4j-redis`. Set `REDIS_URL` and optionally `QUEUE_REDIS_NAMESPACE` (default `default`). Use the same namespace in workers and producers. |
| `sqs` | `SqsQueue` in `laravel4j-database`. Set `SQS_QUEUE_URL` to a standard queue URL. The AWS SDK resolves region and credentials through its default chains. `SQS_ENDPOINT` optionally points to an emulator. The failure journal uses the same PostgreSQL settings as `migrate`. |

```sh
java -jar target/demo.jar migrate
java -jar target/demo.jar queue:work
java -jar target/demo.jar queue:work --once
java -jar target/demo.jar queue:status
java -jar target/demo.jar queue:failed --limit 50
java -jar target/demo.jar queue:inspect "$job_id"
java -jar target/demo.jar queue:retry "$job_id"
```

`queue:status` reports ready, in-flight, delayed, and failed counts. An expired
final lease counts as ready until a worker archives it. `queue:failed` lists
recent failures without printing payloads. `queue:inspect` shows the failure
details and payload for a UUID. Treat that output as application data.
`queue:retry` returns the job to the same backend with its UUID, payload and
retry policy intact and a fresh attempt budget. For PostgreSQL failures
created before V6, retry uses the recorded attempt count as the budget and zero
backoff because V5 did not record the original backoff.

Run workers under a process supervisor. Start multiple copies for concurrency.
`--once` exits after one poll, even if the queue is empty. The default idle
poll interval is 1000 milliseconds (`--poll-ms`) and the default lease is
90 seconds (`--lease-seconds`). Set the lease longer than expected handler
runtime. Workers do not renew leases or forcibly cancel a handler. On
`SIGTERM` or `SIGINT`, the packaged worker wakes from an idle wait and
finishes any poll or job already in progress, including acknowledgment. Give
the supervisor enough time for the handler and acknowledgment before it
force-kills the process.

An exception or unknown job type releases a job after its fixed backoff
unless it was the final attempt. After a crash, a worker can receive the job
again after its lease expires. A worker archives the job after the final
attempt fails or the final lease expires. Delivery is at least once. Keep
handlers idempotent, for example by recording the job UUID under a unique
constraint in the same transaction as the handler's side effects.

### Backend limits

- PostgreSQL uses row locks with `SKIP LOCKED`. Failed-job moves and retries
  are atomic. Job leases prevent expired attempts from settling newer claims.
- Redis uses Lua to atomically claim, settle, archive, and retry jobs. Use a
  standalone Redis 7 or later instance with persistence and a non-evicting
  policy for queue data. Namespaces accept letters, digits, colon, underscore
  and hyphen. Lease and backoff durations are limited to 365 days.
- SQS uses receipt handles and the approximate receive count. Ready, in-flight
  and delayed counts are approximate and may lag. Jobs released with backoff
  remain invisible and count as in flight until their visibility timeout ends.
  The standard queue may
  deliver duplicates and does not guarantee order. Use a dedicated queue
  with zero delivery delay, and omit a native redrive policy or set it above
  the largest job attempt budget so Laravel4j can archive an expired final
  attempt on the next receive. The worker needs `sqs:ReceiveMessage`,
  `sqs:DeleteMessage`, and `sqs:ChangeMessageVisibility`. Use
  `sqs:GetQueueAttributes` for status and `sqs:SendMessage` for dispatch and
  manual retry.
- SQS rounds leases and backoff up to whole seconds. SQS visibility is capped
  at 12 hours from receive, so choose a backoff that fits in the remaining
  visibility window. SQS message size and retention limits apply to the
  serialized job. A failure is journaled before its SQS message is deleted.
  Retried journal rows are kept to suppress re-archiving a redelivered
  original SQS message. Keep those rows for at least the queue's message
  retention period. Sending a retry and committing PostgreSQL are separate
  operations. An ambiguous send or a crash after sending can lead to another
  copy of the retried job with the same UUID.

Laravel's [Queues](https://laravel.com/php/docs/13.x/queues) guide describes
connection selection, worker signals, and failed-job retry. Its
[Horizon](https://laravel.com/php/docs/13.x/horizon) guide describes Redis queue
monitoring and graceful worker termination.

## Durable workflows

`PostgresWorkflows` in `laravel4j-database` runs a fixed sequence of Java steps
through `PostgresQueue`. Apply the queue migrations first, then copy
`io/github/acwilan/laravel4j/database/workflow/postgres.sql` from the database
module into your next application Flyway migration. Use the same PostgreSQL
database and schema for the workflow runner and queue. Register the workflow
handler on every worker that polls this queue.

```java
import io.github.acwilan.laravel4j.database.queue.PostgresQueue;
import io.github.acwilan.laravel4j.database.queue.QueueWorker;
import io.github.acwilan.laravel4j.database.workflow.PostgresWorkflows;
import java.time.Duration;
import java.util.List;
import java.util.Map;

var workflows = new PostgresWorkflows(sql, Map.of("import:v1", List.of(
        step -> readSource(step.state()),
        step -> saveImport(step.transaction(), step.state())
)));
var queue = new PostgresQueue(sql);
var worker = new QueueWorker(queue, Map.of(PostgresWorkflows.JOB_TYPE, workflows.handler()),
        Duration.ofSeconds(30));

workflows.start(importId, "import:v1", sourceReference, 3, Duration.ofSeconds(5));
worker.run(Duration.ofMillis(250));
```

Each step receives the previous step's text result, beginning with the input.
Keep the type and step order stable for active runs. Register a new version
under a new type and retain the older definition while its runs may resume.
Persist and reuse the caller-supplied UUID when retrying a start. Identical
starts share one run. Reusing the UUID with different start parameters fails.
A scheduler can start runs with a UUID that is stable for each scheduled
occurrence.

The queue can redeliver an unfinished step after a worker exits and its lease
expires. Every step has its own attempt budget and backoff. PostgreSQL
commits the step checkpoint, the next job, and consumption of the current
job together. Completed checkpoints survive worker restarts. Writes made
through `step.transaction()` participate in that same commit.

The runner holds the reservation's row lock while the step executes. Keep
steps bounded and set timeouts on external calls so a stuck handler releases
its database transaction. External calls and writes through other
connections can succeed before a step rolls back. For those effects, use
`step.idempotencyKey()` with a destination that deduplicates requests. The
key is stable for the run and zero-based step index across delivery attempts
and manual retries.

`workflows.inspect(importId)` reports the committed state, completed step
count, pending job ID, and terminal queue failure if present. The worker
records terminal failures after the attempt budget is exhausted, including
an expired final lease. After correcting the cause, use
`queue.retry(progress.pendingJob())` to resume from the failed step with a
fresh attempt budget. The existing PostgreSQL `queue:inspect` and
`queue:retry` commands also accept that job ID.

See Laravel's [job chaining](https://laravel.com/php/docs/13.x/queues#job-chaining)
and [task scheduling](https://laravel.com/php/docs/13.x/scheduling).

## Run application commands

```sh
java -jar target/demo.jar --help
java -jar target/demo.jar help serve
java -jar target/demo.jar serve --host 127.0.0.1 --port 8081
java -jar target/demo.jar db:seed --no-interaction owner@example.test
```

Run the JAR without a command to start the server. `serve` accepts a host and an
integer port from 0 through 65535. The flags override `HTTP_HOST` and
`HTTP_PORT`. Use port 0 to let the OS choose a free port. Use `<command> --help`
to see each command’s parameters and options.

With a terminal, `db:seed` and `assign-task` ask for missing arguments and retry
invalid prompt responses. Press Ctrl+D to end input and cancel the command.
In scripts, pass all arguments and use `-n` or `--no-interaction` to disable
prompts even when a terminal is attached. With redirected input the app also
requires explicit arguments. Commands return 0 for success or help, 1 for an
execution failure, and 2 for invalid or missing command input.

The starter registers application commands as Picocli `@Command` methods in
`example.tasks.Main`. Declare options with `@Option` and positional inputs with
`@Parameters`. Put the description and value label on each declaration so they
appear in help. Keep business logic in the application service called by the
command.

### Generate application source files

Build the app and run the commands from the directory containing its POM.

```sh
java -jar target/demo.jar make:controller example.tasks.http.HealthController
java -jar target/demo.jar make:middleware example.tasks.http.RequestTrace
java -jar target/demo.jar make:provider example.tasks.extensions.ExampleProvider
java -jar target/demo.jar make:test example.tasks.http.HealthControllerTest
```

A simple class name uses the `example.tasks` package. A qualified name chooses
the package and its directory under `src/main/java` or `src/test/java`.
Register the generated controller as a route handler, attach the middleware
to a route group, and add a new provider to the list passed to
`Application.start`. Fill in the generated JUnit test and remove its
`@Disabled` annotation when it is ready to run.

If the destination exists, the command reports an error and preserves the
existing file.

## Schedule application commands and jobs

Register recurring work in `configureSchedule` in
`src/main/java/example/tasks/Main.java`. Give each entry a unique, stable
name and use the same names and definitions on every scheduler host. Schedule
expressions use five Unix cron fields in minute, hour, day-of-month, month,
and day-of-week order. Each entry has an explicit Java `ZoneId`.

```java
void configureSchedule(Scheduler scheduler) {
    var zone = java.time.ZoneId.of("America/Guatemala");
    scheduler.cron("queue-report", "0 8 * * MON-FRI", zone,
            () -> runScheduledCommand("queue:status"));
    scheduler.withoutOverlapping("complete-demo-task", "*/15 * * * *", zone,
            Duration.ofMinutes(10),
            () -> dispatchScheduledJob("task.complete", "01234567-89ab-cdef-0123-456789abcdef",
                    3, Duration.ofMinutes(1)));
}
```

Use a task ID from your application in the job example. Scheduled commands
use the ordinary command parser with prompts disabled. Scheduled jobs dispatch
through the configured `QUEUE_BACKEND`. Run `queue:work` to process them.

Run `java -jar target/demo.jar schedule:run` to evaluate the current minute.
In production, invoke it every minute from cron with an absolute path to Java
and the JAR. Supply the same application environment you use for commands and
queue dispatch. Due entries run in registration order. The runner reports
failures, continues with the remaining due entries, and exits with status 1
if any failed. Entries registered with `cron` run on each scheduler that
evaluates the due minute. Missed minutes are skipped. A local minute skipped during a
daylight saving transition has no occurrence, and a repeated local minute has
two occurrences. Use UTC if you need a fixed cadence.

`withoutOverlapping` reserves each due minute on a single scheduler and skips
the occurrence if the previous run still holds its lease. Protected entries
must start within five minutes of their due minute. Set a lease longer than
the longest expected execution. The lease is released on completion and
expires after a crash. For jobs it covers dispatch. Job handlers still need
to tolerate queue redelivery. If a runner crashes after reserving an
occurrence, the scheduler leaves that occurrence claimed and resumes at the
next due minute.

For protected entries, point all schedulers at the same shared cache and
`SCHEDULE_CACHE_NAMESPACE` (default `default`). Use separate namespaces for
independent applications sharing one cache.

- `SCHEDULE_CACHE_BACKEND=postgres` is the default. Run `migrate` to create
  the cache tables in the configured PostgreSQL database and schema.
- `SCHEDULE_CACHE_BACKEND=redis` uses `REDIS_URL`. Use a shared standalone
  Redis server and keep scheduler keys from being evicted.

Laravel's [Task Scheduling](https://laravel.com/php/docs/13.x/scheduling) guide
covers the equivalent cron, timezone, and shared-lock concepts.

## Change the schema and rebuild

Add a new SQL file under `src/main/resources/db/migration`, such as
`V8__add_task_priority.sql`. Flyway tracks applied migrations, so make follow-up
schema changes in a new version. Update the Java record and the typed fields in
`Tasks` when the application starts using the new column.

```sh
./mvnw package
java -jar target/demo.jar migrate
java -jar target/demo.jar
```

The migration and server commands read the same `DB_URL`, `DB_USER`, and
`DB_PASSWORD` settings. Set `HTTP_HOST` and `HTTP_PORT` to change the bind address.
Set `DB_POOL_SIZE` to change the server's maximum concurrent database connections
from the default of 10.
The generated README lists the defaults and how to change the Compose database
port. Rebuilding the JAR also rebuilds the frontend and packages its Vite manifest
and hashed assets.

Inspect migration state and validate history before applying migrations:

```sh
java -jar target/demo.jar migrate:status
java -jar target/demo.jar migrate:validate
```

`migrate:status` lists each migration's version, Flyway state, and description.
It exits with `0` when Flyway can read the status, including on a fresh schema.
`migrate:validate` compares the packaged migrations with the database history.
It exits with `0` when history is consistent, even if migrations are pending,
and with `1` if validation fails, for example when an applied migration's
checksum differs. Both commands leave the schema and migration history intact
and exit with `1` if they cannot connect or run.

### Seed demo tasks

After running `migrate` and registering a development account, seed two demo
tasks for that account with the packaged app.

```sh
java -jar target/demo.jar db:seed owner@example.test
```

The command requires an existing account and uses the configured database.
Each account gets stable task IDs and fixed creation timestamps. Rerunning the
command preserves existing tasks, including edits, and recreates deleted demo
tasks. The seed runs in a single transaction.

## Group database writes in a transaction

The starter uses `laravel4j-database` for its HikariCP pool and jOOQ context.
`DatabaseSettings.postgres(environment, defaults)` reads PostgreSQL connection
settings with application-supplied defaults. `DatabaseSettings.poolSize` reads
`DB_POOL_SIZE` separately for the server. The migration command
passes the connection settings directly to Flyway. The server opens the pool
in `DatabaseProvider` and closes it at shutdown.

### Select a named connection

Create one `DatabaseConnections` registry for the application. Each entry has
its own pool, which opens the first time that connection is selected. The
constructor takes the default connection name. Close the registry at application
shutdown to release its pools.

```java
var environment = Environment.system();
try (var databases = new DatabaseConnections("primary", Map.of(
        "primary", new DatabaseConnections.Connection(DatabaseSettings.named(environment, "primary"), 10),
        "reporting", new DatabaseConnections.Connection(DatabaseSettings.named(environment, "reporting"), 1)))) {
    var primary = databases.connection();
    var reporting = databases.connection("reporting");
    // Use primary.sql() and reporting.sql() for queries on their respective databases.
}
```

This example requires `DB_PRIMARY_URL` and `DB_REPORTING_URL`. Each accepts
optional `_USER` and `_PASSWORD` variables with the same prefix. Names start
with a lowercase ASCII letter and can contain lowercase ASCII letters, digits,
and underscores. Add the corresponding JDBC driver to the application's
runtime dependencies.

| JDBC URL prefix | jOOQ dialect | Migration and query notes |
| --- | --- | --- |
| `jdbc:postgresql:` | `POSTGRES` | Add Flyway's `flyway-database-postgresql` module. The Tasks starter uses PostgreSQL-specific types such as `timestamptz`. |
| `jdbc:sqlite:` | `SQLITE` | Use an absolute file path so pooled connections share the database. SQLite allows one writer at a time. Its Flyway support comes from `flyway-core`. |
| `jdbc:mysql:` | `MYSQL` | Use InnoDB for transactions and add Flyway's `flyway-mysql` module. DDL can implicitly commit. |
| `jdbc:mariadb:` | `MARIADB` | Use InnoDB for transactions and add Flyway's `flyway-mysql` module. DDL can implicitly commit. |
| `jdbc:sqlserver:` | `DEFAULT` | Add Flyway's `flyway-sqlserver` module. jOOQ Open Source renders generic SQL. Use SQL Server syntax explicitly for features such as pagination and generated-value retrieval. |

For each database, configure Flyway with the selected connection's
`dataSource()` and the migration locations appropriate to that schema and engine.
The Tasks starter, including its migrations and database-backed authentication,
uses PostgreSQL. Its existing `DB_URL`, `DB_USER`, `DB_PASSWORD`, and
`DB_POOL_SIZE` settings still apply.

### Run statements on one connection

Use `Database.sql()` for standalone queries. For atomic writes, pass a callback
to `Database.transaction(...)` and execute every statement through the
callback's jOOQ context. The callback's statements share one JDBC connection,
commit when it returns, and roll back when it throws. Keep the context inside
the callback and let failures propagate to the transaction boundary. Each
transaction is scoped to the selected connection.

`Tasks.create` inserts the task and its creation timestamp in one transaction.
The V4 migration adds creation records for new tasks. Existing tasks retain
their data, and deleting a task also deletes its creation record.

## Query and map related records

Use typed jOOQ fields in query predicates so values such as owner IDs and task
UUIDs bind as parameters. In `Tasks`, the `ownedBy` and `withId` conditions
can be composed with `and`. The repository selects the fields it needs and maps
them explicitly into Java records. The `task` mapper is shared by list and
detail queries.

`Tasks.pageForOwner` loads each task's optional creation record with a
`LEFT JOIN` in the page query. Its field converter maps PostgreSQL
`timestamptz` to a UTC ISO 8601 string for the frontend. Older tasks without
a creation record remain visible and have a null `createdAt`.

The task index accepts a positive, one-based `page` query parameter and shows
20 tasks at a time. It orders by title and then by task ID to keep tied titles
in a consistent order. The query reads one extra row to determine whether to
show Next. Invalid page numbers return HTTP 400, and an empty later page
redirects to the first page. Inserts, deletions, and title changes between
requests can shift rows between offset-based pages.

## Work with collections, strings, and helpers

Use Java collections, streams, and records for the workflows covered by Laravel
PHP's [Collections](https://laravel.com/php/docs/13.x/collections),
[Strings](https://laravel.com/php/docs/13.x/strings), and
[Helpers](https://laravel.com/php/docs/13.x/helpers) guides.

| Laravel PHP workflow | Java 25 API |
| --- | --- |
| `collect()->map()->filter()->unique()->values()` | `list.stream().map(...).filter(...).distinct().toList()` returns an unmodifiable list in encounter order for an ordered stream. |
| `flatMap`, `groupBy`, `sortBy`, `implode` | Use `Stream.flatMap`, `Collectors.groupingBy`, `Stream.sorted(Comparator.comparing(...))`, and `Collectors.joining`. For groups in insertion order, supply `LinkedHashMap::new` to `groupingBy`. |
| `Str::contains`, `Str::startsWith`, `Str::replace` | Use `String.contains`, `String.startsWith`, and `String.replace` for literal text. |
| `data_get`, `optional` | Use typed record accessors and `Optional.ofNullable(...).map(...).orElse(...)` for nullable paths. Use `Map.getOrDefault` for a single key in dynamic data. |
| `now()`, `Str::uuid()` | Use `Instant.now(clock)` with an injected `Clock` and `UUID.randomUUID()`. |

For example, transform a list of labels while keeping the first occurrence
of each cleaned value.

```java
var labels = List.of(" Café ", " ", "Inbox", "Café");
var cleaned = labels.stream()
        .map(String::strip)
        .filter(label -> !label.isEmpty())
        .distinct()
        .toList(); // ["Café", "Inbox"]
```

Use `text.toLowerCase(Locale.ROOT)` for locale-independent keys and pass the
user's locale for display casing. For example, `"INBOX"` lowercases to `"inbox"`
with `Locale.ROOT` and `"ınbox"` with `Locale.forLanguageTag("tr")`. Pass an
explicit locale to `NumberFormat.getNumberInstance(locale)` for display numbers.

`String.length()` counts UTF-16 code units. Use
`text.codePointCount(0, text.length())` when you need the number of Unicode code
points. Use `io.github.acwilan.laravel4j.core.UnicodeText.truncate` for previews
that keep extended grapheme clusters, including combining accents and joined
emoji, intact. The limit counts source grapheme clusters. The suffix is added
only when the input is shortened and is outside the limit. Pass an empty suffix
to omit it.

```java
var preview = UnicodeText.truncate("👩🏽‍💻 Café", 1, "…"); // "👩🏽‍💻…"
```

## Store uploaded files and images

Add `io.github.acwilan.laravel4j:laravel4j-storage` at the same version as
Laravel4j core. Inject a `FileStorage` into your handlers to use the same
`put`, `open`, and `delete` operations on either backend. See Laravel's
[File Storage](https://laravel.com/php/docs/13.x/filesystem) and
[Image Manipulation](https://laravel.com/php/docs/13.x/images) guides for the
workflows these APIs follow.

```java
import io.github.acwilan.laravel4j.storage.FileStorage;
import io.github.acwilan.laravel4j.storage.Images;
import io.github.acwilan.laravel4j.storage.LocalStorage;

FileStorage disk = new LocalStorage(Path.of("var", "uploads"));
```

In a multipart handler, after validating that an upload is present, pick a
key on the server and save the bytes. For an image upload, decode and transform
it before writing the derivative.

```java
var upload = request.files().get("photo").getFirst();
String key = "avatars/" + UUID.randomUUID() + ".png";
var thumbnail = Images.read(upload.bytes()).cover(256, 256);
disk.put(key, thumbnail.png(), "image/png");

try (var contents = disk.open(key)) {
    contents.transferTo(destination);
}

// When the application no longer needs the file:
disk.delete(key);
```

For a general attachment, call `disk.put(key, upload.bytes(), contentType)`
with a media type selected by your application, or pass `null`. Local storage
stores the bytes. S3 also records the supplied content type. Keep local disks
in an application-controlled directory outside public assets. Keys use
slash-separated segments starting with an ASCII letter, digit, underscore, or
hyphen. The remaining characters may also include periods, and segments cannot
end in a period. Keys are limited to 1,024 characters and segments to 255.
Opening a missing file raises `NoSuchFileException`. Deleting one is harmless.
Close every stream returned by `open`.

To switch to an existing S3 bucket, construct
`new S3Storage(client, bucket)` with a synchronous AWS SDK `S3Client`.
For AWS S3, configure the SDK region and use its default credentials chain.
For an S3-compatible service, configure its endpoint, region, and credentials,
and enable `forcePathStyle(true)` if required. For providers that only accept
required checksums, set `requestChecksumCalculation(WHEN_REQUIRED)` and
`responseChecksumValidation(WHEN_REQUIRED)` on the SDK builder. Close the
shared client at application shutdown. SDK service and transport errors
propagate to the caller.

Image decoding uses Java Image I/O. It accepts JPEG and PNG from bytes, a
stream, or a storage key. It reads one frame, ignores orientation metadata,
and caps encoded input at 8 MiB. Source images and transform boxes are limited
to 4,096 pixels per side and 8,000,000 total pixels. `fit` preserves aspect
ratio without enlarging the image. `cover` center-crops and scales to the
requested dimensions. Both can produce PNG bytes via `png()`. These limits
apply per image. The multipart body limits still apply when the image comes
from an HTTP upload. Treat an `IOException` during decoding as an invalid
image or read failure and handle storage I/O failures separately in the handler.

## Add Redis or MongoDB

The generated Tasks application uses PostgreSQL. To use Redis or MongoDB in
your application, add the corresponding Maven dependency under
`io.github.acwilan.laravel4j` at your framework version. An application can
use either integration on its own.

### Redis

Add `laravel4j-redis` and set `REDIS_URL`, for example
`redis://127.0.0.1:6379/0`. Use `rediss://` for TLS. The URL can carry
credentials and a Redis database index. Supply credential-bearing URLs through
your deployment's secret store.

```java
try (var redis = RedisStore.from(Environment.system())) {
    redis.set("tasks:recent", "42", Duration.ofMinutes(5));
    Optional<String> recent = redis.get("tasks:recent");
}
```

Import `io.github.acwilan.laravel4j.redis.RedisStore`,
`io.github.acwilan.laravel4j.core.Environment`, `java.time.Duration`, and
`java.util.Optional`. The two-argument `set` writes a persistent value.
`get` returns an empty optional for a missing or expired key. Connection and
command failures propagate as Jedis exceptions, so callers can handle an
outage separately from a cache miss. Create one pooled store at application
startup, inject it where needed, and close it at shutdown.
[Laravel Redis configuration](https://laravel.com/php/docs/13.x/redis)

### MongoDB

Add `laravel4j-mongodb` and set `MONGODB_URI` and `MONGODB_DATABASE`
independently of your SQL settings. For local development, use
`mongodb://127.0.0.1:27017` and a database name such as `task_documents`.
The URI can include driver options such as `serverSelectionTimeoutMS`. Include
`authSource` when your credentials belong to another database.

Use a dedicated Java record or class for your document and map BSON fields
explicitly. The repository assigns the `ObjectId` and passes the stored
`_id` to your read mapper.

```java
import io.github.acwilan.laravel4j.core.Environment;
import io.github.acwilan.laravel4j.mongodb.DocumentMapper;
import io.github.acwilan.laravel4j.mongodb.MongoDocuments;
import org.bson.Document;
import org.bson.types.ObjectId;

record Note(ObjectId id, String title) {}

try (var mongo = MongoDocuments.from(Environment.system())) {
    var notes = mongo.repository("notes", new DocumentMapper<Note>() {
        public Document write(Note note) {
            return new Document("title", note.title());
        }

        public Note read(Document document) {
            return new Note(document.getObjectId("_id"), document.getString("title"));
        }
    });

    ObjectId id = notes.insert(new Note(null, "Draft"));
    notes.replace(id, new Note(id, "Published"));
    var published = notes.find(id);
    notes.delete(id);
}
```

`replace` writes the full document while preserving its ID. It returns
`false` for a missing ID, as does `delete`. `find` returns an empty
optional for a missing ID. Repositories require acknowledged writes. Driver
errors propagate to the caller. Share one
`MongoDocuments` instance across repositories for the database and close it
at application shutdown.
[Laravel MongoDB integration](https://laravel.com/php/docs/13.x/mongodb)

## Test application changes

From the generated app, with a local PostgreSQL test database available:

```sh
./mvnw verify -Pfeature-tests
java -jar target/demo.jar migrate
npx playwright install chromium
npm run test:browser
```

`TasksIT` starts the packaged application and exercises the HTTP routes, migrations,
and a restart. `browser/tasks.spec.ts` tests the same app through Chromium. Set
`PLAYWRIGHT_PORT` if the browser test server's default port, `18080`, is in use.

The generated test sources include `PostgresFixture` and `InertiaTestClient`.
Create one fixture per test with your test database settings. The database role
needs permission to create schemas. Run your migrations with
`fixture.settings().jdbcUrl()` and configure the test server with that same
URL. Use `fixture.connect()` for SQL setup and assertions. Stop the server
before closing the fixture so it can drop its schema and data.

Open a public Inertia page with `client.open("/sign-in")` to start a browser
session. Use `submit` to post credentials and
`assertRedirect(response, 303, "/tasks")` to check the sign-in response.
Visit the destination with the same client to use the session established by
sign-in and refresh its CSRF token. Create a second client for a separate
browser session. For validation, assert the redirect, visit the form, and call
`assertValidationError(form, "title", "Enter a title.")` on that response.

## Rate-limit routes and accounts

Attach a policy from `io.github.acwilan.laravel4j.core.RateLimiter` as route
group middleware. A route policy shares one quota across all requests to the
group. An account policy gives each authenticated account its own quota. Use
distinct policy names for independent quotas.

```java
var limiter = new RateLimiter(cache);

router.group("/exports", limiter.route("exports", 100, Duration.ofMinutes(1)),
        exports -> exports.post("/", exportController::create));

router.group("/reports", auth, authenticated ->
        authenticated.group("/", limiter.account("reports", 20, Duration.ofMinutes(1),
                        request -> request.session().get("accountId", String.class).orElseThrow()),
                reports -> reports.get("/", reportController::index)));
```

In this example, the application's `auth` middleware verifies the account
before the limiter reads its stable ID from the session. Supply the ID from
trusted authentication state. The limiter hashes policy names and account IDs
in cache keys. A missing or blank account key fails the request.

The quota counts attempts before the handler runs. Windows align to Unix time
in whole seconds. For example, a one-minute window resets on the minute. A
rejected request returns HTTP 429 without invoking the handler. Responses
include `X-RateLimit-Limit` and `X-RateLimit-Remaining`. A rejection also
includes `Retry-After` in whole seconds and `X-RateLimit-Reset` as a Unix
timestamp in seconds. When policies are nested, the outer policy counts the
attempt first. The response reports the blocking policy or, if all policies
admit the request, the innermost policy.

Use one `MemoryCacheStore` for a single process or a
`RedisCacheStore` or `PostgresCacheStore` for a shared quota. Configure the
same store namespace, policy names, quotas, and windows on every instance and
keep instance clocks synchronized. Custom stores need an atomic implementation
of `CacheStore.increment` to support rate limiting. The default implementation
throws `UnsupportedOperationException`, which propagates to the application's
error handler. Cache eviction or data loss can reset a quota early. Apply the
cleanup guidance below to expired entries.

See [Laravel rate limiting](https://laravel.com/php/docs/13.x/rate-limiting)
and [route middleware](https://laravel.com/php/docs/13.x/routing#rate-limiting).

## Cache values and coordinate work

Inject an `io.github.acwilan.laravel4j.core.cache.CacheStore` into code that
needs cached strings or named lock leases. Use `get` for an optional value,
`put` for a time-limited value, `forever` for a value without a TTL, and
`forget` to remove a live value. Use `add` to atomically write a value only
when its key is missing or expired. Use non-null text keys and values without
NUL characters. Keep keys and namespaces short enough for the backend’s key
limits. TTLs and leases use whole milliseconds and require at least one
millisecond.

| Store | Setup and guarantees |
| --- | --- |
| `MemoryCacheStore` in `laravel4j-core` | Share one instance between threads. Values and locks live in that instance and disappear on restart. Expiration uses Java's monotonic clock. Call `purgeExpired()` periodically for workloads with many distinct keys. |
| `PostgresCacheStore` in `laravel4j-database` | Copy the bundled [PostgreSQL schema](../database/src/main/resources/io/github/acwilan/laravel4j/database/cache/postgres.sql) into a new application Flyway migration. Include the PostgreSQL JDBC driver and construct the store with `database.sql()` and a namespace. Use an autocommit context and the same primary database, schema, and namespace on all instances. PostgreSQL supplies the clock and resolves contention through unique keys. Schedule deletion of expired rows from both tables with `WHERE expires_at <= clock_timestamp()` to reclaim space. |
| `RedisCacheStore` in optional `laravel4j-redis` | Use `RedisCacheStore.from(Environment.system(), namespace)` with `REDIS_URL` and close it at application shutdown. All participants must use the same standalone Redis server, database index, and namespace. Redis enforces expiration and performs acquisition and owner-checked release atomically. Use a non-evicting configuration for locks. Restart durability depends on persistence settings, and failover or data loss can invalidate leases. |

A lock uses its own key space. `tryLock` attempts to acquire a lease once and
returns an empty result if a live owner already holds it. Release the lock in
a `finally` block, or hand the key and owner token to another process using the
same shared store. Only the current token can release the lease. Each
acquisition generates a fresh token, so a late release cannot remove a
successor's lease.

```java
var owner = cache.tryLock("tasks:rebuild-summary", Duration.ofSeconds(30));
if (owner.isPresent()) {
    try {
        rebuildSummary();
    } finally {
        cache.releaseLock("tasks:rebuild-summary", owner.orElseThrow());
    }
}
```

Size the lease for the duration of the protected work. Once the lease expires,
another caller can acquire the lock while the original caller is still running.
The token authorizes release and cannot fence writes to another system. Store
failures propagate to callers. For the PHP reference, see
[Laravel Cache](https://laravel.com/php/docs/13.x/cache).

## Call an external HTTP service

Create one `OutboundHttpClient` per service and inject it into the code that
makes requests. Reuse it across calls to share connections and close it when
its owning service or provider shuts down. It uses Java's HTTP client and
returns redirects as responses.

```java
import io.github.acwilan.laravel4j.core.OutboundHttpClient;
import java.net.URI;
import java.time.Duration;

record Forecast(String city, int degrees) {}

try (var weather = OutboundHttpClient.builder(URI.create("https://weather.example/api/"))
        .header("Accept", "application/json")
        .connectTimeout(Duration.ofSeconds(2))
        .timeout(Duration.ofSeconds(5))
        .retry(3, Duration.ofMillis(200))
        .build()) {
    Forecast forecast = weather.get("forecast?city=Chicago")
            .throwIfFailed()
            .json(Forecast.class);
}
```

Targets are relative URI references. A leading slash starts from the host root.
Use `send(Method, target)` for a request without a body or
`sendJson(Method, target, value)` to send a Java record or another JSON value.
Responses expose status, headers, bytes, a UTF-8 string body, and typed JSON.
HTTP errors are returned as responses. `throwIfFailed()` raises a
`StatusException` for 4xx and 5xx and keeps the response available through
`response()`. Transport failures and invalid response JSON raise
`IOException`. A timed-out exchange raises `HttpTimeoutException`.

The default connect timeout is 10 seconds. The default request timeout is 30
seconds per attempt and covers the response body. By default the framework
makes one attempt. With `retry(attempts, delay)`, the attempt count includes
the first call. Retries cover connection failures, timeouts, and HTTP 502,
503, or 504 responses without a `Retry-After` header. The caller can inspect
other responses, including 429 and responses with `Retry-After`. GET, HEAD,
PUT, and DELETE can use the configured retries. To replay POST or PATCH, pass
`RetryMode.ALLOW_NON_IDEMPOTENT` on that call only when the upstream operation
can safely receive the same request again, such as when it deduplicates
requests. A timeout can occur after the upstream service receives a write.

For application tests, build the same client configuration with `fake` and
inject it in place of the real client. The callback can inspect the JDK
request, return a response, or raise a transport error without making a
network call.

```java
try (var weather = OutboundHttpClient.builder(URI.create("https://weather.example/api/"))
        .fake(request -> {
            if (!request.method().equals("GET") || !request.uri().getPath().equals("/api/forecast")) {
                throw new AssertionError("Unexpected weather request");
            }
            return OutboundHttpClient.Response.json(200, new Forecast("Chicago", 21));
        })) {
    Forecast forecast = weather.get("forecast?city=Chicago").json(Forecast.class);
}
```

## Integrate billing, feature flags, and observability

The [package cross-reference](../ROADMAP.md#first-party-package-workflows) maps
the Laravel PHP 13.x package index to Laravel4j workflows. Add Java
dependencies through Maven and wire their clients into your application at
startup with [constructor injection](#configure-the-application-and-start-providers).

### Redirect to Stripe or Paddle checkout

Register a POST route behind your existing session authentication and CSRF
middleware. Select the plan on the server and resolve its checkout URL in an
application billing service. Inject the service into your route handler and
pass its URL to this helper. Configure the allowed host separately for each
provider and environment. Use `java.net.URI` and Laravel4j's `Response`.

- For Stripe, return the URL from a server-created Checkout Session for the
  authenticated account. Pass your internal account reference when creating
  the session and use the same Stripe SDK idempotency key when retrying that
  checkout attempt. See [Stripe Checkout](https://docs.stripe.com/api/checkout/sessions/create).
- For Paddle, create or reuse an automatically collected transaction for
  that account and return its `checkout.url`. The configured host is the
  default payment link's host. Its payment page loads Paddle.js, which opens
  the checkout for the transaction in the query string.
  See [Paddle transaction checkout](https://developer.paddle.com/build/transactions/pass-transaction-checkout/).

```java
private static Response redirectToCheckout(URI checkout, String allowedHost) {
    if (!"https".equalsIgnoreCase(checkout.getScheme())
            || !allowedHost.equalsIgnoreCase(checkout.getHost())
            || checkout.getRawUserInfo() != null
            || (checkout.getPort() != -1 && checkout.getPort() != 443)) {
        throw new IllegalArgumentException("Unexpected checkout origin");
    }
    return Response.redirect(checkout.toASCIIString());
}
```

Update entitlements from verified provider webhooks. Verify the signature
against the raw request body before parsing, correlate the provider customer
or subscription with the local account, and record the provider event ID in
the same database transaction as the entitlement update. Use the provider's
current subscription state when events arrive out of order. Treat the
checkout return page as a confirmation screen and read entitlement state
from your application database.

### Evaluate a feature flag for an account

Resolve the account ID on the server from the authenticated session. Inject
an immutable rollout map loaded from server configuration and evaluate the
flag before choosing a handler or adding an Inertia prop. Keep the existing
authorization policy on both paths. Accounts absent from the rollout use the
existing behavior.

```java
private static boolean newReportsEnabled(Map<String, Boolean> rollout, String accountId) {
    return rollout.getOrDefault(accountId, false);
}
```

For a managed rollout, use an [OpenFeature Java provider](https://openfeature.dev/docs/reference/technologies/server/java/)
and pass the account ID as the evaluation context's targeting key. Evaluate
the flag with a default of `false` and reuse the result throughout the request.

### Send metrics and inspect requests

Run the [OpenTelemetry Java agent](https://opentelemetry.io/docs/zero-code/java/agent/)
with the packaged application. Export JVM metrics and supported HTTP
instrumentation over OTLP to your collector. Build dashboard panels for
request rate, 5xx responses, and latency percentiles, and use sampled
traces to investigate individual requests. Keep route labels bounded and
configure access controls and retention on the dashboard and trace store.

```sh
OTEL_SERVICE_NAME=tasks OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318 \
  java -javaagent:/path/to/opentelemetry-javaagent.jar -jar target/demo.jar
```

For local diagnostics, this Java Flight Recorder example records a business
route's duration and result. Import `jdk.jfr.Event`, `jdk.jfr.Name`, and
`java.util.function.Supplier`. Wrap a handler with
`observe("GET /reports", () -> reports.index(request))` using a fixed route
label. The example records an uncaught handler failure as 500 and propagates
it. Use the HTTP instrumentation for final response codes if error middleware
translates exceptions into other statuses.

```java
private static Response observe(String route, Supplier<Response> handler) {
    var event = new RequestOutcome();
    event.route = route;
    event.status = 500;
    event.begin();
    try {
        var response = handler.get();
        event.status = response.status();
        return response;
    } finally {
        event.commit();
    }
}

@Name("example.RequestOutcome")
static final class RequestOutcome extends Event {
    String route;
    int status;
}
```

Start the app with
`-XX:StartFlightRecording=name=tasks,settings=profile,filename=tasks.jfr,dumponexit=true`
and inspect the recording with `jfr print --events example.RequestOutcome tasks.jfr`.
The event captures the static route label and status. Keep request bodies,
cookies, and customer identifiers out of event fields.

## Expose tools and resources over MCP

Add the optional Maven dependency `io.github.acwilan.laravel4j:laravel4j-mcp`
at the same version as the framework. During route setup, create an
`McpEndpoint` and explicitly mount it. The endpoint uses the official Java MCP
SDK and accepts stateless Streamable HTTP requests with JSON responses.

The authentication callback validates each request's bearer token and returns
the application's user, or `Optional.empty()` when credentials are missing or
invalid. Use the application's existing token verifier. Pass an
`Authorization<U, A>` with an application policy for each registered policy
resource, just as you would for a web route.

```java
record EchoInput(String message) {}

var endpoint = new McpEndpoint<>("support", "1.0",
        tokenAuthenticator::user, authorization);

var echo = McpSchema.Tool.builder().name("echo")
        .description("Echo a message")
        .inputSchema(McpJsonDefaults.getMapper(), """
                {"type":"object","properties":{"message":{"type":"string","minLength":1}},
                 "required":["message"],"additionalProperties":false}
                """)
        .build();
endpoint.tool(echo, EchoInput.class, Ability.USE_SUPPORT, support, (user, input) ->
        McpSchema.CallToolResult.builder().addTextContent(input.message()).build());

var uri = "app://support/guide";
var guide = McpSchema.Resource.builder(uri, "Support guide").mimeType("text/plain").build();
endpoint.resource(guide, Ability.READ_SUPPORT, support, user ->
        McpSchema.ReadResourceResult.builder(List.of(
                McpSchema.TextResourceContents.builder(uri, support.guideFor(user))
                        .mimeType("text/plain").build()))
                .build());

endpoint.mount(router, "/mcp/support");
```

Import `McpEndpoint` from `io.github.acwilan.laravel4j.mcp` and use the SDK's
`McpSchema` and `McpJsonDefaults` for metadata and responses. Tool calls validate
against the advertised JSON Schema before binding arguments to the Java input
type. Policies filter discovery and are evaluated again on every tool call or
resource read. The handlers receive the authenticated user.

Configure the MCP client with the endpoint URL and an `Authorization: Bearer …`
header. Use HTTPS for remote clients. The transport accepts requests without
an `Origin` header from native MCP clients and rejects requests carrying an
`Origin` header. Register handlers and policies at startup before mounting the
endpoint. The adapter currently supports tools and fixed-URI resources over
HTTP.

## Configure HTTP errors and health probes

Use `ErrorHandling.defaults()` for a generic plain-text 500 and structured
failure reporting through `System.Logger`. The default JSON log message
includes the event, HTTP method, exception type, and source location. It omits
request paths, credentials, and exception messages.

Pass an explicit `ErrorHandling` to `Application.start` when you need your own
reporter or a public error page. The reporter receives the HTTP method and
exception. The response supplier receives no exception and must return a 5xx
response. Both callbacks can run concurrently. A failing reporter falls back
to the default log, and a failing or invalid renderer falls back to the
generic 500. Validation and explicit HTTP exceptions keep their existing
response behavior.

```java
var errors = new ErrorHandling(
        failure -> reporter.report(failure.exception()),
        () -> Response.json(500, Map.of("message", "Internal Server Error")));
var app = Application.start(host, port, providers, SessionStore.inMemory(), errors);
```

Mount probes with `Health.mount(router, "/health/live", "/health/ready", check)`.
Supply a readiness check for dependencies required to serve traffic. Liveness
returns 200 independently of that check. Readiness returns 200 when it passes
or 503 when it returns false or throws. Set timeouts on dependency operations
and configure the probe timeout to allow for those operations. See the
[starter deployment guide](../cli/src/main/resources/starter/README.md#deploy-the-packaged-app)
for packaged web and worker commands.
