# v0.2.0 release gate

Checked 2026-07-12 on macOS, Java 25 (compiling for Java 21), Node 22.23.1, and pnpm 11.11.0.

## Observed envelope

- Process-local fan-out delivered 100 events to 1,000 exact-topic subscribers (100,000 synchronous deliveries) and released all subscriptions. This is a bounded regression scenario, not a production benchmark.
- Repeated publication of 10,000 events did not grow broker subscription state.
- Real embedded-Tomcat tests observed `ready`, 20 ms heartbeats, invalidation delivery, reconnect, authorization rejection, and cleanup after client disconnect.
- Runtime bounds are explicit: 1,000 connections, 64 topics per connection, 64 queued events per client, and 4,096-byte request-target/event limits by default. Queue overflow closes the slow connection.
- A 15-second heartbeat is about four comment frames per minute per connection. Verify ingress delivery and size on the deployment's actual proxy; this check does not claim a network bandwidth figure.

The conservative v0.1 support position is therefore **at most the configured defaults, after a deployment-specific test through the real ingress**. The 1,000-connection setting is a safety ceiling, not a measured capacity promise. Reduce it when the host application's memory, file-descriptor, proxy, or upstream limits are lower.

Reconsider WebFlux only when a repeatable ingress load test at the required concurrency exceeds either the application's memory budget or a 1-second p95 invalidation-delivery target, after ordinary Tomcat, queue, timeout, and JVM tuning. MVC implementation preference alone is not a trigger.

## Verification

| Gate | Result |
| --- | --- |
| `./mvnw -f java/pom.xml clean verify -Pwith-examples` | Pass locally; [main CI](https://github.com/khopland/sse-query-bridge/actions/runs/29212173203) also passed both Docker-backed Redis two-instance/outage-recovery tests |
| `pnpm install --frozen-lockfile` | Pass |
| `pnpm test` | Pass: 7 library tests; example has no frontend test files |
| `pnpm typecheck` | Pass for both packages and example frontend |
| `pnpm build && pnpm check:packages` | Pass: tsdown build, packed ESM imports, declarations, publint/ATTW, and Vite consumer bundle |
| `pnpm pack` for both public packages | Pass; tarballs contain only dist files, package metadata, README, and LICENSE |

## Install a release candidate without publishing

Run **Release candidate dry run** from the intended commit, then download and extract its `release-candidate-<commit>` artifact. The artifact contains:

- `maven/`: a file-based Maven repository with `0.1.0-SNAPSHOT` Java artifacts;
- `npm/`: the exact `0.1.0` package tarballs produced by the verified build.

Point a test application's Maven repository at the extracted directory:

```xml
<repository>
  <id>sse-query-bridge-release-candidate</id>
  <url>file:///absolute/path/to/release-candidate/maven</url>
</repository>
```

Use version `0.1.0-SNAPSHOT` for `io.github.khopland.ssequerybridge:sse-query-bridge-core`, `sse-query-bridge-spring-boot-starter`, and `sse-query-bridge-redis`. Install the Node packages directly from their tarballs:

```sh
pnpm add /absolute/path/to/release-candidate/npm/khopland-sse-query-bridge-0.1.0.tgz
pnpm add /absolute/path/to/release-candidate/npm/khopland-sse-query-bridge-tanstack-0.1.0.tgz
```

Run the consumer's build and tests, then start it and verify an authenticated SSE connection, `ready`, invalidation delivery, reconnect resynchronization, and Redis delivery between two instances. Record the workflow run URL, commit SHA, consumer commit, and results here before release. No registry or public release is involved.

## Release-candidate evidence

This candidate was produced before selecting the final public version. It validates the artifact contents and consumer contract; `v0.2.0` is required because npm already contains the `0.1.x` line.

- Workflow: [Release candidate dry run #29212197020](https://github.com/khopland/sse-query-bridge/actions/runs/29212197020)
- Commit: `72ff46855b1e1019f5459c90c23ebc768dc8be1f`
- Artifact: `release-candidate-72ff46855b1e1019f5459c90c23ebc768dc8be1f`
- Maven: an external Java 21 project resolved the starter and Redis modules solely from the downloaded file repository and compiled successfully.
- npm: an external pnpm project installed both downloaded `0.1.0` tarballs; Node ESM imports and a Vite production bundle succeeded.
- Runtime: CI for the same commit passed authenticated SSE/reconnect coverage and two-instance Redis outage/recovery tests.

## Open release blockers

- Close or explicitly de-scope every open P0/P1 milestone issue. Issue state, not locally present code, is the release record.
- Exercise the chosen production ingress at the intended connection count and confirm immediate `ready`, unbuffered heartbeats, p95 delivery below one second, memory within its budget, and complete connection cleanup after churn.
- Set both Maven and npm packages to `0.2.0` before creating the public `v0.2.0` tag; the release workflow intentionally rejects mismatched versions.
