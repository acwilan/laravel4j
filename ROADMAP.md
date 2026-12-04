# Laravel4j roadmap

Laravel4j gives JVM developers a Laravel-style path from a generated project to
a working web application. The 0.1 developer preview proves that workflow with
a Tasks app on Java 25, PostgreSQL, and Inertia + React. The next milestone
turns that demo into a starter developers can use for a multi-user application.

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

The goal is workflow parity for common tasks such as scaffolding an app, securing
a resource, evolving a schema, running jobs, and testing the result. Laravel4j
expresses those workflows with Java APIs, JVM libraries, and Maven artifacts.

| Area | Laravel4j today | Next parity milestone | Laravel PHP reference |
| --- | --- | --- | --- |
| Routing and middleware | Explicit routes, path parameters, and nested middleware groups | Named routes, URL generation, resource routes, and typed parameter binding | [Routing](https://laravel.com/php/docs/13.x/routing) |
| Application composition | Constructor injection and explicit wiring | A provider lifecycle for registering shared services and optional modules | [Service container](https://laravel.com/php/docs/13.x/container), [service providers](https://laravel.com/php/docs/13.x/providers) |
| Validation and sessions | Bean Validation, session-backed form errors, and CSRF in the Inertia adapter | Consistent JSON validation responses and sessions shared across app instances | [Validation](https://laravel.com/php/docs/13.x/validation), [sessions](https://laravel.com/php/docs/13.x/session) |
| Frontend and starter kits | One React CRUD starter with packaged Vite assets | An authenticated React starter, followed by Inertia partial reloads and deferred props | [Frontend](https://laravel.com/php/docs/13.x/frontend), [starter kits](https://laravel.com/php/docs/13.x/starter-kits) |
| Models and database | Typed SQL and versioned migrations in the starter | Reusable transactions, pagination, relationship queries, factories, and seed data | [Eloquent](https://laravel.com/php/docs/13.x/eloquent), [migrations](https://laravel.com/php/docs/13.x/migrations) |
| Console and scaffolding | CLI project generation and a starter migration command | App commands and generators for common application files | [Artisan](https://laravel.com/php/docs/13.x/artisan) |
| Authentication and authorization | CSRF-protected, shared Tasks demo | Sign-in, registration, password reset, email verification, and resource policies | [Authentication](https://laravel.com/php/docs/13.x/authentication), [authorization](https://laravel.com/php/docs/13.x/authorization) |
| Jobs and scheduled tasks | Planned | A PostgreSQL-backed queue, a worker command, retries, failed-job handling, and a scheduler | [Queues](https://laravel.com/php/docs/13.x/queues), [task scheduling](https://laravel.com/php/docs/13.x/scheduling) |
| Cache, storage, and notifications | Planned | Cache and storage adapters, followed by mail and notifications | [Cache](https://laravel.com/php/docs/13.x/cache), [file storage](https://laravel.com/php/docs/13.x/filesystem), [notifications](https://laravel.com/php/docs/13.x/notifications) |
| Real-time updates | Later | Event broadcasting with authorized subscriptions | [Broadcasting](https://laravel.com/php/docs/13.x/broadcasting) |
| Testing | JUnit HTTP tests, a PostgreSQL integration test, and a Playwright smoke test | Reusable test clients, isolated database fixtures, and fakes for jobs and notifications | [Testing](https://laravel.com/php/docs/13.x/testing) |

## Proposed milestones

### Authenticated applications

Extend the Tasks starter with accounts and per-user task ownership. Add named
routes, reusable database configuration and transaction helpers, and a test
client with session and CSRF support. The starter should demonstrate that two
signed-in users can manage their own tasks and that policy tests reject access
to each other's records.

### Background work and deployment

Add app commands, a PostgreSQL queue and worker, and recurring tasks. Define
retry, failure, and restart behavior before adding more queue backends. Add
structured logs, health endpoints, shared sessions, and deployment documentation
for running the web and worker processes independently. Demonstrate that queued
jobs can complete after a worker restart and that failed jobs can be inspected
and retried.

### Integrations and a stable release

Add cache, file storage, mail, and notification adapters. Build on those
integrations with broadcasting and richer Inertia support. Track durable
workflows as a separate JVM capability beyond the initial queue and scheduler.
Before a 1.0 release, publish versioned Maven artifacts, document API stability
and upgrade paths, and verify the generated app against those published artifacts.
