# v0.1.0 release gate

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
| `./mvnw -f java/pom.xml clean verify -Pwith-examples` | Pass: core, MVC starter, Redis unit tests, and example backend; Redis Testcontainers test skipped because Docker was unavailable |
| `pnpm install --frozen-lockfile` | Pass |
| `pnpm test` | Pass: 7 library tests; example has no frontend test files |
| `pnpm typecheck` | Pass for both packages and example frontend |
| `pnpm build && pnpm check:packages` | Pass: tsdown build, packed ESM imports, declarations, publint/ATTW, and Vite consumer bundle |
| `pnpm pack` for both public packages | Pass; tarballs contain only dist files, package metadata, README, and LICENSE |

## Open release blockers

- Run Redis outage/recovery and two-instance delivery with Docker available. The integration test exists but was skipped locally; this gate is unresolved.
- Run the example against actual release-candidate registry coordinates. Local reactor artifacts and npm tarballs pass, but nothing was published during this check.
- Close or explicitly de-scope every open P0/P1 milestone issue. Issue state, not locally present code, is the release record.
- Exercise the chosen production ingress at the intended connection count and confirm immediate `ready`, unbuffered heartbeats, p95 delivery below one second, memory within its budget, and complete connection cleanup after churn.

