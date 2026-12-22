# Changelog

This project follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## Unreleased

### Fixed

- TanStack adapter: a write that arrived while a query's first response was still being read was lost,
  and the query kept the old data. It now refetches as soon as that response is in.
- The starter no longer fails to start in an application with several `Clock` beans.

### Changed

- The starter no longer adds a `Clock` bean or uses the application's. An application that injected the
  starter's `Clock` must declare its own.
- `@khopland/budstikke-tanstack` accepts compatible newer versions of `@khopland/budstikke` instead of
  exactly its own version.

### Documentation

- The HTTP/1.1 connection limit, read replicas, and queries that make several requests.

## 0.4.0 - 2026-12-22

Several nodes can now share invalidations through Postgres instead of Redis. Upgrading from 0.3.0
needs no code changes, and the npm packages are the same apart from their version.

### Added

- `budstikke-postgres`: carries invalidations between nodes over Postgres `LISTEN`/`NOTIFY`, so
  applications that already have Postgres need no Redis. Select it with `budstikke.provider: postgres`.
- A `budstikke` health component for the Redis and Postgres buses, when Spring Boot's health support is
  present. A bus that is not up shows as `DEGRADED` and does not change the overall status. See
  [operations](docs/operations.md#health).

### Documentation

- Custom buses: `publish` must not take a connection from the pool the writing transaction uses, which
  deadlocks the pool under load.

## 0.3.0 - 2026-12-22

The first release under the name Budstikke. Upgrading from SSE Query Bridge 0.2.0 takes changes in
both the backend and the frontend: see the
[migration guide](docs/migrating-from-sse-query-bridge.md).

### Changed

- **Breaking:** renamed from SSE Query Bridge to Budstikke. Maven coordinates are now
  `io.github.khopland.budstikke:budstikke-*`, Java packages `io.github.khopland.budstikke`, npm
  packages `@khopland/budstikke` and `@khopland/budstikke-tanstack`, configuration properties
  `budstikke.*`, metrics `budstikke.*` and the stream endpoint `/budstikke/live`.
- **Breaking:** protocol v2 replaces protocol v1 entirely. Query responses report the tags they
  read (`Live-Tags`, signed `Live-Token`), browsers subscribe with a `POST` stream to
  `/budstikke/live`, and invalidations carry tag sets. Frontends no longer map topics to
  query keys, and subscriptions need no access policy.
- **Breaking:** Java API. `Live` (`reads`, `invalidate`) replaces `UpdateNotifier`; `LiveHub`,
  `LiveBus`, `InMemoryBus`, `TagTokens` and `Tags` replace `InvalidationEvent`,
  `InvalidationPublisher`, `InvalidationSubscriber`, `ExactTopicFanout` and `TopicAccessPolicy`;
  `RedisLiveBus` replaces `RedisPubSubTransport`. Multi-node deployments must set
  `budstikke.secret`.
- **Breaking:** JavaScript API. `createLive` replaces `BudstikkeClient`; `createLiveQueries`
  replaces `createTanStackBridge`.
- Catch-up: a write between a query's read and its subscription is reported when the stream opens,
  and lost streams reconnect with their tokens caught up instead of refetching everything.
- Invalidations inside a transaction are published once, after commit; mutation responses carry
  `Live-Invalidated` so the calling tab refetches at once.
- Redis inbound message limit default raised to 64 KiB.
- Refetches reuse the open stream: a token whose tags the ready stream already covers is taken over
  without a new subscribe request (`live.mark()`, `watch(token, { since })`).
- The TanStack adapter watches a query's token only while the query is observed.
- The browser client keeps within the stream limits (`maxTokensPerStream`, `maxTagsPerStream`) and
  does not retry `400`/`413` responses until its tokens change.
- `LiveBus.subscribeGaps`: a bus can report that it may have missed invalidations, and the hub then
  invalidates every open stream and moves its catch-up horizon. The Redis bus reports a gap on every
  resubscribe, resends publishes that failed, and adds the `budstikke.redis.gaps` counter.
- The subscribe endpoint enforces `max-request-bytes` while reading the body, also for chunked
  requests.

- Redis publishes happen on a background thread with retries, so a slow or unreachable Redis no
  longer blocks the thread that made the write. Large sets are split into messages of at most 64 tags.
- `Live.invalidate` from an after-commit callback, such as a `@TransactionalEventListener`, is
  published instead of lost. A commit whose outcome is unknown publishes too.
- Fixed a race where a stream opening while the last other stream of a tag closed never received that
  tag's invalidations.
- The browser client backs off when consecutive streams reject tokens or die right after becoming
  ready, instead of refetching in a tight loop, and reports an endpoint that answers with something
  other than an event stream, such as a login page.
- Rejected tokens with more than 64 tags are reported stale when `max-tags-per-token` is raised, and
  tokens too long to verify are refused when signed.
- The protocol and Redis JSON no longer depend on the application's Jackson configuration.
- CI also covers JDK 25 and WebKit, and runs the TanStack adapter on the oldest supported version.
- A [migration guide](docs/migrating-from-sse-query-bridge.md) from SSE Query Bridge 0.2.0.
- Every published Java module comes with a CycloneDX SBOM, and CI scans dependencies for known
  vulnerabilities.
- A load test in `loadtest/` that fails when any simulated tab misses a write.
- Fixed a lost invalidation when a tab moved to a new stream while the old one still held a write in
  its coalescing window. Covered tokens are now caught up for the last moments (`LiveHub`
  `handoverWindow`).
- A node at `max-connections` checks its streams when it refuses one, so clients can return within
  seconds of a proxy restart instead of up to two heartbeat intervals later.
- Open streams no longer hold up Spring Boot's graceful shutdown until it times out.

### Earlier changes

- Redis and in-memory runnable examples.
- Configurable Redis Pub/Sub inbound message-size limit.
- SSE connection admission is atomic and failed startup releases its resources.
- Event-size limits use the serialized UTF-8 payload rather than a character estimate.
- Protocol validation rejects unsafe SSE IDs and impossible calendar timestamps consistently.
- Snapshot package versions are derived from the current package version.
- Compatibility, security ownership, operational metrics, and release gates now state the tested
  contract rather than broad or historical claims.
- Documentation links are checked in CI.
- Build and test against Spring Boot 4.2.1. Toolchain updates: TypeScript 7, Vite 8, Vitest 5,
  tsdown 0.23, Playwright 1.66, Maven 3.10, and Node 24-based GitHub Actions.

## 0.2.0 - 2026-07-13

### Added

- Protocol v1 draft for best-effort SSE invalidation hints and reconnect resynchronization.
- Initial Java, TypeScript, Redis, and example workspaces.

### Changed

- Redis transport changed from Streams to non-durable Pub/Sub.

[Unreleased]: https://github.com/khopland/budstikke/compare/v0.4.0...main
[0.4.0]: https://github.com/khopland/budstikke/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/khopland/budstikke/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/khopland/budstikke/compare/v0.1.2...v0.2.0
