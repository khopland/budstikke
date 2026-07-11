# SSE Query Bridge

SSE Query Bridge is an early, private implementation of an open-source Spring Boot starter for
invalidating frontend queries when backend data changes. It uses Server-Sent Events (SSE), supports
exact topic subscriptions, and can fan updates across multiple server instances with Redis Streams.

> Status: pre-v1 prototype. Coordinates and APIs are provisional.

## Repository layout

- `java/sse-query-bridge-core` — transport-neutral event contracts
- `java/sse-query-bridge-spring-boot-starter` — Spring Boot 4 MVC endpoint and in-memory provider
- `java/redis` — Redis Streams provider for multi-instance deployments
- `js/packages/core` — same-origin EventSource client
- `js/packages/tanstack-query` — TanStack Query invalidation adapter
- `js/packages/react` — React topic-registration hook
- `examples/mvc-react` — runnable Spring MVC + React two-tab showcase

## Current baseline

- Java 21
- Spring Boot 4.1
- Spring MVC
- TanStack Query 5
- React 18+
- Apache License 2.0 (planned before publication)

## Build

```bash
cd java
mvn test
```

```bash
cd js
corepack pnpm install
corepack pnpm build
corepack pnpm typecheck
corepack pnpm test
```

See [the frontend README](js/README.md) for the current TypeScript API. Redis deployment guidance,
release metadata, and the license file are part of the next implementation slice.

The [MVC + React showcase](examples/mvc-react/README.md) demonstrates the full update flow locally.
