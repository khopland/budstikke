# Operations

The starter defaults to a 30-minute connection timeout, 15-second heartbeats, 1,000 connections,
64 topics per connection, a 64-event client queue, and 4096-byte request-target, serialized JSON
event-data, and Redis message limits.
Configure these under `sse-query-bridge` for the capacity of the host application.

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
client must be disconnected rather than allowed unbounded buffering. Monitor at least active
connections, rejected subscriptions, subscriber failures, slow-client disconnects, invalid events,
reconnects, Redis state, and publish failures. Metric names remain experimental until v1.

Event IDs and timestamps are diagnostic only. They do not establish global ordering or a replay
cursor.
