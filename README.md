# SSE Query Bridge

SSE Query Bridge connects backend changes to frontend cache invalidation over Server-Sent Events
(SSE). HTTP queries remain the source of truth; bridge events only say which exact topic may be
stale.

> **Status:** experimental pre-v0.1. APIs, coordinates, and configuration may change before the
> first release. The implementation is in progress and packages are not ready for production use.

The [version 1 protocol](docs/protocol-v1.md) specifies best-effort live delivery. Events can be
lost or duplicated, there is no replay, and clients resynchronize active query mappings after every
connection or reconnection.

## Start here

- [Quickstart](docs/quickstart.md) — build the repository and understand the planned integration
- [Topic design](docs/topics.md) — choose safe, stable routing names
- [Custom connectors](docs/custom-connectors.md) — add a JMS, Kafka, or other backend transport
- [Security](SECURITY.md) — deployment requirements and vulnerability reporting
- [Operations](docs/operations.md) — proxies, Redis failure, shutdown, and monitoring
- [Compatibility](docs/compatibility.md) — planned v0.1 runtime support
- [Contributing](CONTRIBUTING.md) — local checks and change rules

## Repository layout

- `java/sse-query-bridge-core` — transport-neutral event contracts and exact-topic fan-out
- `java/sse-query-bridge-spring-boot-starter` — Spring MVC endpoint and local provider
- `java/sse-query-bridge-redis` — Redis Pub/Sub provider for multi-instance deployments
- `js/packages/core` — framework-free, same-origin EventSource client
- `js/packages/tanstack-query` — TanStack Query adapter
- `examples/simple-mvc-in-memory` — single-instance Spring MVC + React example
- `examples/redis` — Redis-backed, two-instance Spring MVC + React example

## Build the current workspace

Requirements: Java 21, Maven, Node.js, and Corepack.

```bash
cd java
mvn test
```

```bash
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm typecheck
corepack pnpm test
```

See the [quickstart](docs/quickstart.md) for both runnable examples. The project is licensed under
[Apache-2.0](LICENSE); publication still waits for the remaining release gates.
