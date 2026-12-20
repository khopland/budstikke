# SSE Query Bridge

SSE Query Bridge connects backend changes to frontend cache invalidation over Server-Sent Events
(SSE). HTTP queries remain the source of truth; bridge events only say which exact topic may be
stale.

> **Status:** v0.2.0 is the latest experimental release. The project is working toward a stable
> v1; APIs and configuration may still change before then.

The [version 1 protocol](docs/protocol-v1.md) specifies best-effort live delivery. Events can be
lost or duplicated, there is no replay, and clients resynchronize active query mappings after every
connection or reconnection.

## Start here

- [Quickstart](docs/quickstart.md) — install the published packages or run the examples
- [Topic design](docs/topics.md) — choose safe, stable routing names
- [Custom connectors](docs/custom-connectors.md) — add a JMS, Kafka, or other backend transport
- [Security](SECURITY.md) — deployment requirements and vulnerability reporting
- [Operations](docs/operations.md) — proxies, Redis failure, shutdown, and monitoring
- [Compatibility](docs/compatibility.md) — the runtime matrix exercised in CI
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

Requirements: JDK 21, Node.js 22.18 or newer, and Corepack. The repository pins Maven through its
wrapper and pnpm through `packageManager`.

```bash
./mvnw --batch-mode --no-transfer-progress -f java/pom.xml verify -Pwith-examples
```

```bash
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm check:api
corepack pnpm typecheck
corepack pnpm test
corepack pnpm check:packages
```

See the [quickstart](docs/quickstart.md) for installation and both runnable examples. The project is
licensed under [Apache-2.0](LICENSE).
