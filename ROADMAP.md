# Laravel4j roadmap

Laravel4j gives JVM developers a Laravel-style path from a generated project to
a working web application. The 0.1 developer preview delivers a Tasks app on
Java 25, PostgreSQL, and Inertia + React. The next milestone turns that demo
into a multi-user application.

Follow progress in the [Laravel4j PHP Parity project](https://github.com/users/acwilan/projects/3).

## Current implementation

- **HTTP runtime.** Embedded Jetty runs handlers on virtual threads. Applications
  register routes and nested middleware groups explicitly, use path parameters,
  decode bounded JSON bodies into Java types, and compose services through
  ordinary constructors.
- **Browser workflow.** The Inertia v3 adapter serves the initial HTML shell and
  subsequent JSON visits, handles redirects and asset version changes, and carries
  Bean Validation errors across redirects. Browser mutations use CSRF tokens
  backed by Jetty's in-memory sessions.
- **Starter project.** The CLI generates a standalone Maven project with React
  and TypeScript, a PostgreSQL 18 Compose setup, and a Tasks CRUD example. The
  starter owns the database wiring and uses Java records, typed jOOQ queries,
  HikariCP, and Flyway SQL migrations. Its executable JAR includes the Vite assets.
- **Verification.** The repository contains JUnit tests for the HTTP and Inertia
  modules. The generated starter includes a PostgreSQL integration test for CRUD,
  running migrations twice, and persistence across restarts, plus a Chromium
  smoke test. The CI workflow builds the framework and runs both starter suites.

## Parity with Laravel PHP 13.x

The milestones cover the Laravel PHP framework and AI catalog by developer
workflow. Laravel4j expresses those workflows through Java APIs, JVM libraries,
and Maven artifacts. The issues track behavior and verification for each
capability. Package mappings below show where the corresponding workflows
are covered. [Laravel PHP 13.x documentation](https://laravel.com/php/docs/13.x)

The Laravel installation workflow maps to the [starter and release issue](https://github.com/acwilan/laravel4j/issues/46).
Agentic development maps to the [AI development guidance issue](https://github.com/acwilan/laravel4j/issues/44).
Laravel4j's contribution workflow lives in the [contributor guide](docs/development.md)
and [repository guidelines](AGENTS.md).

## Milestones

### Authenticated applications

Generate a multi-user Tasks app with account recovery and per-user access. Two signed-in users can manage their own tasks, and the application denies access across accounts.

[GitHub milestone](https://github.com/acwilan/laravel4j/milestone/1).

- [Application configuration and providers](https://github.com/acwilan/laravel4j/issues/1)
- [Named routes and resource routing](https://github.com/acwilan/laravel4j/issues/2)
- [Request handling and validation](https://github.com/acwilan/laravel4j/issues/3)
- [Session lifecycle and shared sessions](https://github.com/acwilan/laravel4j/issues/4)
- [Credential hashing and encryption](https://github.com/acwilan/laravel4j/issues/5)
- [Session authentication](https://github.com/acwilan/laravel4j/issues/6)
- [Authorization policies](https://github.com/acwilan/laravel4j/issues/7)
- [Account recovery and email verification](https://github.com/acwilan/laravel4j/issues/8)
- [Authenticated Tasks starter](https://github.com/acwilan/laravel4j/issues/9)
- [Application test support](https://github.com/acwilan/laravel4j/issues/10)

### Data and developer tools

Turn the starter's data and console wiring into reusable application tools. Exercise migrations, typed queries, and starter generation against the database support documented for each workflow.

[GitHub milestone](https://github.com/acwilan/laravel4j/milestone/2).

- [Database configuration and transactions](https://github.com/acwilan/laravel4j/issues/11)
- [Typed queries and model relationships](https://github.com/acwilan/laravel4j/issues/12)
- [API resources and serialization](https://github.com/acwilan/laravel4j/issues/13)
- [Migration commands](https://github.com/acwilan/laravel4j/issues/14)
- [Factories and seed data](https://github.com/acwilan/laravel4j/issues/15)
- [Named connections and supported databases](https://github.com/acwilan/laravel4j/issues/16)
- [Redis and MongoDB integrations](https://github.com/acwilan/laravel4j/issues/17)
- [Application commands and prompts](https://github.com/acwilan/laravel4j/issues/18)
- [Code generators and package extensions](https://github.com/acwilan/laravel4j/issues/19)
- [Collections, strings, and helpers](https://github.com/acwilan/laravel4j/issues/20)

### Background work and deployment

Run web and worker processes independently. Queued jobs survive worker restarts, failed jobs can be inspected and retried, and operators can verify service readiness.

[GitHub milestone](https://github.com/acwilan/laravel4j/milestone/3).

- [Application events and request context](https://github.com/acwilan/laravel4j/issues/21)
- [PostgreSQL job queue and worker](https://github.com/acwilan/laravel4j/issues/22)
- [Queue backends and worker operations](https://github.com/acwilan/laravel4j/issues/23)
- [Scheduled commands and jobs](https://github.com/acwilan/laravel4j/issues/24)
- [Concurrency and child processes](https://github.com/acwilan/laravel4j/issues/25)
- [Errors, logging, health, and deployment](https://github.com/acwilan/laravel4j/issues/26)
- [Rate limiting](https://github.com/acwilan/laravel4j/issues/27)
- [Outbound HTTP client](https://github.com/acwilan/laravel4j/issues/28)
- [Cache stores and locks](https://github.com/acwilan/laravel4j/issues/29)
- [File storage and images](https://github.com/acwilan/laravel4j/issues/30)
- [Mail, notifications, and service fakes](https://github.com/acwilan/laravel4j/issues/31)

### Frontend and ecosystem

Support multiple starter and rendering options. Provide patterns for API access, real-time events, localization, search, and integrations used by Laravel PHP applications.

[GitHub milestone](https://github.com/acwilan/laravel4j/milestone/4).

- [Server-rendered views and asset helpers](https://github.com/acwilan/laravel4j/issues/32)
- [Inertia protocol extensions](https://github.com/acwilan/laravel4j/issues/33)
- [Additional starter variants](https://github.com/acwilan/laravel4j/issues/34)
- [API tokens and OAuth integrations](https://github.com/acwilan/laravel4j/issues/35)
- [Broadcasting and private channels](https://github.com/acwilan/laravel4j/issues/36)
- [Localization and internationalized validation](https://github.com/acwilan/laravel4j/issues/37)
- [Search and indexing](https://github.com/acwilan/laravel4j/issues/38)
- [Live form validation](https://github.com/acwilan/laravel4j/issues/39)
- [Ecosystem workflow integrations](https://github.com/acwilan/laravel4j/issues/40)

### AI and stable release

Offer optional AI and MCP modules and publish versioned Maven artifacts. Verify the published release by generating, building, migrating, and testing a clean app.

[GitHub milestone](https://github.com/acwilan/laravel4j/milestone/5).

- [AI SDK and model providers](https://github.com/acwilan/laravel4j/issues/41)
- [Conversational apps and agents](https://github.com/acwilan/laravel4j/issues/42)
- [MCP tools and resources](https://github.com/acwilan/laravel4j/issues/43)
- [AI development guidance and starter](https://github.com/acwilan/laravel4j/issues/44)
- [Durable workflows](https://github.com/acwilan/laravel4j/issues/45)
- [Stable artifacts and upgrade policy](https://github.com/acwilan/laravel4j/issues/46)

## First-party package workflows

This cross-reference covers all 24 entries in the Packages section of the
[Laravel PHP 13.x documentation index](https://laravel.com/php/docs/13.x/packages).
Herd is included as additional local development tooling.

| Laravel PHP packages and tooling | Laravel4j workflow | Tracking issue |
| --- | --- | --- |
| Cashier for Stripe and Paddle, Pennant, Pulse, Telescope | [Billing, feature-flag, and observability examples](docs/application-guide.md#integrate-billing-feature-flags-and-observability) | [Ecosystem workflow integrations](https://github.com/acwilan/laravel4j/issues/40) |
| Dusk | HTTP fixtures and Playwright browser tests | [Application test support](https://github.com/acwilan/laravel4j/issues/10) |
| Envoy, Homestead, Octane, Sail, Valet, Herd | Packaged Jetty and Docker Compose workflows, process lifecycle, local setup, and deployment examples | [Errors, logging, health, and deployment](https://github.com/acwilan/laravel4j/issues/26) |
| Fortify | Session authentication and the [account recovery issue](https://github.com/acwilan/laravel4j/issues/8) | [Session authentication](https://github.com/acwilan/laravel4j/issues/6) |
| Folio | Explicit Java route registration and resource routes | [Named routes and resource routing](https://github.com/acwilan/laravel4j/issues/2) |
| Head, Mix | JVM views and Vite packaging, with the [Inertia extensions issue](https://github.com/acwilan/laravel4j/issues/33) for optional SSR | [Server-rendered views and asset helpers](https://github.com/acwilan/laravel4j/issues/32) |
| Horizon | Worker inspection and failed-job retry | [Queue backends and worker operations](https://github.com/acwilan/laravel4j/issues/23) |
| Passport, Sanctum, Socialite | Scoped API tokens, social sign-in, and OAuth authorization-server integration | [API tokens and OAuth integrations](https://github.com/acwilan/laravel4j/issues/35) |
| Pint | Documented Java and TypeScript tooling and the release verification workflow | [Stable artifacts and upgrade policy](https://github.com/acwilan/laravel4j/issues/46) |
| Precognition | Validation-only form requests | [Live form validation](https://github.com/acwilan/laravel4j/issues/39) |
| Prompts | Typed, testable console prompts | [Application commands and prompts](https://github.com/acwilan/laravel4j/issues/18) |
| Reverb | Authorized subscriptions and WebSocket broadcasting | [Broadcasting and private channels](https://github.com/acwilan/laravel4j/issues/36) |
| Scout | Search adapters and indexing | [Search and indexing](https://github.com/acwilan/laravel4j/issues/38) |
