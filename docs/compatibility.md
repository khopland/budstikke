# Compatibility

The matrix describes the intended v0.1 support target. Until v0.1 is released, every entry is
experimental and validated only to the extent covered by the current test suite.

| Area | v0.1 target | Notes |
| --- | --- | --- |
| Java | 21+ | Build baseline is Java 21. |
| Spring Boot | 4.1.x | Spring MVC only; WebFlux is out of scope. |
| Browser transport | Native `EventSource` | Same-origin credentials; evergreen browsers. |
| JavaScript | ESM-only | Node is needed for tooling, not browser runtime. |
| TanStack Query | 5.x | Adapter owns topic-to-query-key mappings. |
| React | 18+ | Use core lifecycle disposal; no React package is planned for v0.1. |
| Redis | Pub/Sub-compatible deployment | Optional multi-instance live fan-out; no replay. |
| Protocol | v1 | Exact topics; incompatible wire changes require a new version. |

Patch releases may add compatible validation or configuration. Before v1.0, minor releases may
change experimental APIs with release-note guidance. The protocol's version field governs wire
compatibility independently of package versions.
