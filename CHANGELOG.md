# Changelog

This project follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## Unreleased

### Added

- Exact-topic fan-out as a reusable core primitive and guidance for custom transport connectors.
- Redis and in-memory runnable examples.
- Configurable Redis Pub/Sub inbound message-size limit.

### Changed

- Main now targets the 0.3.0 development line.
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

[Unreleased]: https://github.com/khopland/sse-query-bridge/commits/main
[0.2.0]: https://github.com/khopland/sse-query-bridge/compare/v0.1.2...v0.2.0
