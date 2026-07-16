# SSE Query Bridge protocol v1

SSE Query Bridge carries cache-staleness hints from a Spring application to its browser clients. HTTP queries remain the source of truth.

## Delivery contract

- Delivery is best effort. Events can be lost or duplicated.
- Events are ordered only as observed on one live SSE connection.
- The server does not replay events and the client does not acknowledge them.
- Every new or re-established connection starts with a `ready` event.
- The browser must treat every `ready` event as a possible gap and resynchronize all active local query mappings once. Resynchronization means marking those queries stale/refetching through the application's query library.
- An `invalidate` event is a hint to invalidate locally registered mappings for its exact topic. It is not a data-change record.

This contract makes disconnects safe without pretending to provide durable or exactly-once delivery.

## SSE events

The endpoint responds with `text/event-stream`. Both event types carry compact JSON in the SSE `data` field.

### `ready`

Sent once for every accepted HTTP stream, before invalidations on that stream:

```text
event: ready
data: {"version":1}
```

### `invalidate`

```text
id: 1740000000000-1
event: invalidate
data: {"version":1,"id":"1740000000000-1","topic":"tenant:acme/orders","occurredAt":"2026-07-12T20:00:00Z"}
```

Fields:

| Field | Contract |
| --- | --- |
| `version` | Integer protocol version. Version 1 clients reject other values. |
| `id` | Non-blank opaque identifier, at most 128 characters, containing no CR, LF, or NUL. It supports diagnostics and duplicate tolerance; it is not a replay cursor. The JSON value and SSE `id` must match. |
| `topic` | Exact, case-sensitive topic matching the grammar below. |
| `occurredAt` | UTC RFC 3339 instant with a four-digit year, produced by the publishing application. It is diagnostic metadata, not an ordering guarantee. |

Unknown fields may be ignored. Missing, wrongly typed, or unsupported-version fields make the event invalid; invalid events are reported through the client error callback and never delivered to application listeners.

Servers send a comment heartbeat about every 15 seconds. Heartbeats have no application semantics.

## Topics and subscriptions

Topics are opaque routing names shared by the backend and frontend. They are not frontend query keys.

- Grammar: `[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}`.
- Matching is exact and case-sensitive.
- Topics must never contain PII, secrets, access tokens, or user-supplied free text. They occur in request URLs and may be recorded by browsers, proxies, and access logs.
- A request contains at most 64 distinct topics and the complete request target is at most 4096 bytes by default.
- Missing or empty topic subscriptions are rejected by default. Version 1 has no public wildcard/global subscription.
- The host application authenticates the endpoint and authorizes every normalized topic for the current principal.

Implementations may configure lower limits. Raising them is an operational decision and does not alter the protocol.

## Canonical API shape

Names can follow language conventions, but implementations preserve these boundaries.

```java
public record InvalidationEvent(int version, String id, String topic, Instant occurredAt) {}

public interface InvalidationPublisher {
    void publish(InvalidationEvent event);
}

public interface InvalidationSubscriber {
    Subscription subscribe(Set<String> exactTopics, Consumer<InvalidationEvent> consumer);
}
```

```ts
export interface BridgeEvent {
  readonly version: 1
  readonly id: string
  readonly topic: string
  readonly occurredAt: string
}

client.registerTopics(topics)
client.subscribeEvents(listener)
client.subscribeResync(listener)
client.close()

tanstackBridge.register({ topic, queryKey })
```

The framework-free browser client owns connection and topic registration. Cache adapters own `topic -> query key` mappings. The backend never sends frontend cache keys.

## Explicit non-goals for v1

- Replay, persistence, acknowledgements, and exactly-once delivery
- Wildcard or pattern subscriptions
- Unfiltered/global browser streams
- Server-authored frontend query keys
- WebSocket, WebFlux, Kafka, RSocket, or CloudEvents variants
- Cross-origin token transport or a bespoke authorization framework

These require a new measured use case and, where wire behavior changes, a new protocol version.

## Canonical fixtures

[`protocol/fixtures/v1.json`](../protocol/fixtures/v1.json) is the shared language-neutral fixture. Every case declares whether it targets the Java event model, the browser client, or both. Java and TypeScript tests must execute their targeted cases rather than maintain divergent copies.
