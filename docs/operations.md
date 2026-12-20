# Operations

All settings live under `sse-query-bridge`:

| Property | Default | Meaning |
| --- | --- | --- |
| `provider` | `memory` | `memory` (single node) or `redis`. A custom `LiveBus` bean replaces either. |
| `secret` | random per process | Token secret, at least 32 bytes, shared by every node. Required unless the bus is in-memory. |
| `endpoint` | `/sse-query-bridge/live` | The stream endpoint. |
| `token-ttl` | `12h` | How long a token can subscribe. An expired token makes its query refetch. |
| `catch-up-window` | `60s` | How long each node remembers invalidations for [catch-up](protocol-v2.md#catch-up). |
| `clock-skew` | `2s` | Margin for clock differences between nodes. Errs towards extra refetches. |
| `coalesce-window` | `25ms` | Invalidations for one stream within this window go out as one event. |
| `heartbeat-interval` | `15s` | Comment heartbeats; clients drop a stream silent for three intervals. |
| `connection-timeout` | `30m` | Streams are closed after this; clients reconnect and are caught up. |
| `max-connections` | `1000` | Streams per node. A safety ceiling, not a measured capacity. |
| `max-tokens-per-stream` / `max-tags-per-token` / `max-tags-per-stream` | `256` / `64` / `1024` | Request limits. |
| `max-request-bytes` | `262144` | Largest subscribe request body. |
| `redis.channel` | `sse-query-bridge:invalidations` | Redis Pub/Sub channel. |
| `redis.max-message-bytes` | `65536` | Larger inbound Redis messages are dropped before decoding. |

## Reverse proxy

The stream is a long-lived `POST` that responds with `text/event-stream`:

- disable response buffering and compression for it (the response sets `X-Accel-Buffering: no`);
- set idle timeouts well above the heartbeat interval;
- allow `POST` with a JSON body and preserve cookies; and
- budget one long-lived connection per open tab. Prefer HTTP/2: when the page adds queries, the
  client briefly holds two streams while it moves to a new one.

## Multiple nodes

Set `provider: redis` (or declare your own `LiveBus`) and the same `secret` on every node. Any node
can serve any request: tokens are verified with the shared secret, and every node receives every
invalidation and matches it against its own streams. No sticky sessions are needed.

The bus is not durable. A node cut off from Redis misses invalidations for its streams while the
outage lasts; local writes still reach local streams. Alert on the Redis state and failures, and
keep in mind that HTTP stays authoritative: affected queries are corrected on their next refetch or
when the stream reconnects.

## Restarts and shutdown

On shutdown the node closes its streams. Clients reconnect elsewhere with all their tokens marked
fresh. Tokens read before the new node's catch-up horizon (for a fresh node, its start time) are
reported stale and their queries refetch once. Expect a short burst of refetches after a deploy.

## Metrics

Registered when the application has a `MeterRegistry`; names are experimental.

| Instrument | Type | Meaning |
| --- | --- | --- |
| `sse.query.bridge.streams.active` | Gauge | Open streams on this node. |
| `sse.query.bridge.streams.opened` / `.closed` | Counters | Lifetime streams. |
| `sse.query.bridge.streams.dropped` | Counter | Streams closed after a write failure. |
| `sse.query.bridge.invalidations.published` | Counter | Sets published through `Live.invalidate`. |
| `sse.query.bridge.invalidations.publish.failures` | Counter | Publishes the bus refused. The caller is never failed for this. |
| `sse.query.bridge.invalidations.delivered` | Counter | `invalidate` events written to streams. |
| `sse.query.bridge.tokens.rejected` | Counter | Invalid tokens presented on subscribe. A sudden rise usually means a secret mismatch between nodes. |
| `sse.query.bridge.redis.state` | Gauge | 0 connecting, 1 up, 2 degraded, 3 closed. |
| `sse.query.bridge.redis.events.published` / `.delivered` | Counters | Redis publishes, and messages received from other nodes. |
| `sse.query.bridge.redis.failures` | Counter | Redis publish, subscription or inbound-message failures. |

## First responses

| Signal | Response |
| --- | --- |
| `tokens.rejected` rises steadily | Check that every node has the same `secret`. Clients refetch rejected queries, so this shows up as extra load, not stale data. |
| Active streams near `max-connections` | Check traffic and tab counts; scale out rather than removing the cap. |
| Redis state not up | Restore Redis. Data stays correct over HTTP; cross-node freshness resumes on recovery. |
| `streams.dropped` rises | Look for slow clients or proxies that buffer the stream. |
