# Operations

The starter defaults to a 30-minute connection timeout, 15-second heartbeats, 1,000 connections,
64 topics per connection, a 64-event client queue, and 4096-byte request-target, serialized JSON
event-data, and Redis message limits.
Configure these under `sse-query-bridge` for the capacity of the host application.

The 1,000-connection default is a safety ceiling, not a measured capacity promise. Lower it when
the host's heap, CPU, file-descriptor, proxy, or upstream limits are smaller. Raise it only after a
deployment-specific test through the real ingress.

## Reverse proxy

The SSE route must remain streaming:

- disable response buffering and compression that waits for large chunks;
- set idle/read timeouts comfortably above the server's roughly 15-second heartbeat interval;
- do not cache or transform `text/event-stream` responses;
- preserve authentication cookies and query parameters; and
- budget for one long-lived connection per active browser tab.

Verify this through the real ingress: a client should receive `ready` immediately and heartbeat
comments without buffered bursts.

## Redis and multiple instances

The Redis transport uses Pub/Sub for live fan-out. Set `sse-query-bridge.provider=redis`; the channel
defaults to `sse-query-bridge:invalidations` and is configurable with
`sse-query-bridge.redis.channel`. It is deliberately non-durable: an
instance disconnected from Redis misses messages. Existing browser connections must remain safe
because reconnect/resynchronization, not Redis history, repairs uncertainty.

Treat Redis loss as degraded invalidation, not source-data loss. Alert on subscriber disconnects
and publish failures, restore connectivity, and rely on ordinary HTTP reads plus client resync.
Do not describe Redis Pub/Sub as a queue or replay log.

Inbound Pub/Sub messages larger than `sse-query-bridge.redis.max-message-bytes` are dropped
before JSON decoding; the default is 4096 bytes. Blank source IDs, missing events, malformed events,
and unsupported protocol versions are also dropped and reported as transport failures.

## Graceful shutdown

On shutdown, stop accepting streams, close existing SSE connections, unsubscribe transport
listeners, and then terminate. Browsers reconnect elsewhere and the new stream's `ready` event
forces resynchronization. Keep the load-balancer drain period long enough for connection closure to
reach clients.

## Capacity and diagnostics

Enforce connection, request-target, topic-count, event-size, and per-client queue limits. A slow
client is disconnected rather than allowed unbounded buffering. The following tag-free Micrometer
instruments are registered when the host supplies a `MeterRegistry`:

| Instrument | Type | Meaning |
| --- | --- | --- |
| `sse.query.bridge.connections.active` | Gauge | Accepted SSE connections that have not closed. |
| `sse.query.bridge.connections.opened` / `.closed` | Counters | Lifetime accepted and closed connections. A sustained difference should match the active gauge. |
| `sse.query.bridge.events.published` | Counter | Invalidations published through `UpdateNotifier`. |
| `sse.query.bridge.events.delivered` | Counter | SSE frames successfully written, including ready and heartbeat frames. |
| `sse.query.bridge.events.dropped` | Counter | Connections closed after queue overflow, serialization, or delivery failure. |
| `sse.query.bridge.events.ready` / `.resync` | Counters | Accepted streams told to resynchronize. Both currently advance once per stream. |
| `sse.query.bridge.authorization.denied` | Counter | Topic-policy rejections. Spring Security rejections are owned by the host's metrics. |
| `sse.query.bridge.subscriber.failures` | Counter | Application subscriber callbacks that failed and were isolated. |
| `sse.query.bridge.redis.state` | Gauge | Redis transport state: 0 connecting, 1 up, 2 degraded, 3 closed. |
| `sse.query.bridge.redis.events.published` / `.delivered` | Counters | Successful Redis publishes and subscriber callback deliveries. |
| `sse.query.bridge.redis.failures` | Counter | Redis publish, subscription, or inbound-message failures. |

Metric names and meanings remain experimental until v1. Browser reconnect attempts are not a
server metric; capture them from client state changes if the deployment needs that signal.

## Minimal alerts and response

| Signal | First response |
| --- | --- |
| Active connections remain near `max-connections` or authorization denials spike | Check traffic and authentication policy, then scale or lower the advertised envelope. Do not simply remove the cap. |
| `events.dropped` or `subscriber.failures` increases | Inspect slow-client, serialization, and callback logs; reproduce with the configured queue and event-size limits. |
| Redis state is not up or `redis.failures` increases | Restore Redis connectivity and credentials. HTTP data remains authoritative; clients resynchronize when streams reconnect. |
| Opened minus closed diverges from active after churn | Treat it as a lifecycle leak and stop increasing capacity until heap, threads, and subscriptions return to baseline. |

Event IDs and timestamps are diagnostic only. They do not establish global ordering or a replay
cursor.
