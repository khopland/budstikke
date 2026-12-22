# Operations

All settings live under `budstikke`:

| Property | Default | Meaning |
| --- | --- | --- |
| `provider` | `memory` | `memory` (single node), `redis` or `postgres`. A custom `LiveBus` bean replaces any of them. |
| `secret` | random per process | Token secret, at least 32 bytes, shared by every node. Required unless the bus is in-memory. |
| `endpoint` | `/budstikke/live` | The stream endpoint. |
| `token-ttl` | `12h` | How long a token can subscribe. An expired token makes its query refetch. |
| `catch-up-window` | `60s` | How long each node remembers invalidations for [catch-up](protocol-v2.md#catch-up). |
| `clock-skew` | `2s` | Margin for clock differences between nodes. Errs towards extra refetches. |
| `coalesce-window` | `25ms` | Invalidations for one stream within this window go out as one event. |
| `heartbeat-interval` | `15s` | Comment heartbeats; clients drop a stream silent for three intervals. |
| `connection-timeout` | `30m` | Streams are closed after this; clients reconnect and are caught up. |
| `max-connections` | `1000` | Streams per node. A safety ceiling, not a measured capacity. |
| `max-tokens-per-stream` / `max-tags-per-token` / `max-tags-per-stream` | `256` / `64` / `1024` | Request limits. |
| `max-request-bytes` | `262144` | Largest subscribe request body. Enforced while reading, also for chunked requests. |
| `redis.channel` | `budstikke:invalidations` | Redis Pub/Sub channel. |
| `redis.max-message-bytes` | `65536` | Larger inbound Redis messages are dropped before decoding. |
| `postgres.channel` | `budstikke_invalidations` | Notification channel: letters, digits and underscores, at most 63. |
| `postgres.url` / `.username` / `.password` | the `DataSource`'s | Connection settings for the bus alone. |

## Reverse proxy

The stream is a long-lived `POST` that responds with `text/event-stream`:

- disable response buffering and compression for it (the response sets `X-Accel-Buffering: no`);
- set idle timeouts well above the heartbeat interval;
- allow `POST` with a JSON body and preserve cookies;
- serve the site over HTTP/2 or HTTP/3. Browsers allow about six HTTP/1.1 connections per origin,
  shared by all tabs, so around six open tabs use them all and every other request to the origin
  waits; and
- budget one long-lived connection per open tab. When the page starts reading new
  tags, the client briefly holds two streams while it moves to a new one. Refetches that read the
  same tags reuse the open stream.

## Multiple nodes

Add `budstikke-redis` or `budstikke-postgres`, and set `provider` to `redis` or `postgres` (or declare
your own `LiveBus`) and the same `secret` on every node. Any node
can serve any request: tokens are verified with the shared secret, and every node receives every
invalidation and matches it against its own streams. No sticky sessions are needed.

The bus is not durable, so it makes up for outages in two ways:

- **Inbound.** Each time a node subscribes to the channel again, it reports a
  [gap](protocol-v2.md#delivery-between-nodes). Every stream on that node is told that all of its
  tags are stale, and those queries refetch once. Expect a burst of refetches on that node when the
  broker comes back.
- **Outbound.** A background thread sends to the broker, so an outage never delays the request that made
  the write. Invalidations it cannot send are kept (up to 10,000 tags) and retried every second and
  on reconnect; on shutdown the node spends up to two seconds sending what is left. Past the limit, the
  node sends a gap message instead, and every node refetches everything once.

Local writes always reach local streams. Alert on the bus state and failures. HTTP stays
authoritative throughout.

### Postgres

The bus opens two connections per node, one to listen and one to send, with the settings of the
application's `DataSource`. They are not taken from its pool, so count them against
`max_connections`; they show up as `budstikke` in `pg_stat_activity`.

- **Connection poolers.** `LISTEN` does not work through a transaction-pooling proxy such as PgBouncer:
  it succeeds, but no notification ever arrives. The bus logs a warning when it seems to be behind a
  pooler. Point `postgres.url`, `.username` and `.password` directly at Postgres; the rest of the
  application can keep using the pooler.
- **Primary only.** Standbys refuse `LISTEN` and `NOTIFY`.
- **Shared databases.** Notifications reach every listener in the same database, whatever the schema.
  Give each application its own `postgres.channel`.

### Health

With Spring Boot's health support on the classpath, the Redis and Postgres buses report as the
`budstikke` component of `/actuator/health`: `UP`, or `DEGRADED` with the state in its details.
`DEGRADED` leaves the overall status alone, because the node still serves correct data and taking it
out of rotation would not help. Turn it off with `management.health.budstikke.enabled: false`.

## Capacity

Size `max-connections` above the number of open tabs you expect per node:

- **Leave headroom for moves.** A tab that starts reading new tags opens its new stream before
  closing the old one. On a node at its limit that is refused with `503`: the tab stays live for what
  it already reads, and the client retries with backoff.
- **Closed tabs linger.** A node notices a closed connection only when a write to it fails, up to two
  heartbeat intervals later, and the stream counts until then. A node that has to refuse a stream
  checks all of its streams at once, so a mass reconnect recovers in a second or two.

- **Budget heap.** Each open stream held about 110 KB of heap on Tomcat in the load test, so 1,000
  streams need about 110 MB and 3,000 about 330 MB on top of the application. Leave room for a mass
  reconnect as well: a node that raised its limit to 3,000 streams ran out of memory during one with
  a 384 MB heap, and handled it with 768 MB.

The [load test](../loadtest/README.md) runs two nodes, Redis and nginx, and checks that no tab is left
stale. Run it on your own hardware for numbers that mean something there.

## HTTP caching

Responses that call `live.reads(...)` carry a token bound to the current user. Do not let a shared
cache (CDN or proxy) store them: mark them `Cache-Control: private` or `no-store`.

## Read replicas

An invalidation goes out as soon as the write commits on the primary, and browsers refetch at once. A
refetch that reads a replica which has not applied the write yet gets the old data, and nothing tells
it to refetch again. Read live queries from the primary, or call `live.invalidate(...)` only once the
replicas have the write.

## Restarts and shutdown

On shutdown the node refuses new streams and closes the open ones before the web server's graceful
shutdown starts, so they do not hold it up. Clients reconnect elsewhere with all their tokens marked
fresh. Tokens read before the new node's catch-up horizon (for a fresh node, its start time) are
reported stale and their queries refetch once. Expect a short burst of refetches after a deploy.

## Metrics

Registered when the application has a `MeterRegistry`; names are experimental.

| Instrument | Type | Meaning |
| --- | --- | --- |
| `budstikke.streams.active` | Gauge | Open streams on this node. |
| `budstikke.streams.opened` / `.closed` | Counters | Lifetime streams. |
| `budstikke.streams.dropped` | Counter | Streams closed after a write failure. |
| `budstikke.invalidations.published` | Counter | Sets published through `Live.invalidate`. |
| `budstikke.invalidations.publish.failures` | Counter | Publishes the bus refused. The caller is never failed for this. |
| `budstikke.invalidations.delivered` | Counter | `invalidate` events written to streams. |
| `budstikke.tokens.rejected` | Counter | Invalid tokens presented on subscribe. A sudden rise usually means a secret mismatch between nodes. |
| `budstikke.redis.state` | Gauge | 0 connecting, 1 up, 2 degraded, 3 closed. |
| `budstikke.redis.events.published` / `.delivered` | Counters | Redis messages sent (one may combine several invalidations, at most 64 tags), and messages received from other nodes. |
| `budstikke.redis.failures` | Counter | Redis publish, subscription or inbound-message failures. |
| `budstikke.redis.gaps` | Counter | Gaps reported: resubscriptions, and gap messages from other nodes. |
| `budstikke.postgres.state`, `.events.published`, `.events.delivered`, `.failures`, `.gaps` | As for Redis | The same for the Postgres bus. One message holds up to 7,500 bytes of tags. |

## First responses

| Signal | Response |
| --- | --- |
| `tokens.rejected` rises steadily | Check that every node has the same `secret`, and that the stream endpoint sees the same authenticated user as the query endpoints. Clients refetch rejected queries, backing off up to 15 seconds, so this shows up as extra load and slower updates. |
| Active streams near `max-connections` | Check traffic and tab counts; scale out rather than removing the cap. |
| Redis or Postgres bus state not up | Restore the broker. For Postgres, the log has the connection error. Data stays correct over HTTP; cross-node freshness resumes on recovery. |
| `streams.dropped` rises | Look for slow clients or proxies that buffer the stream. |
