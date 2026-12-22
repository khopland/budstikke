# Migrating from SSE Query Bridge 0.2.0

Budstikke is SSE Query Bridge under a new name, with a new protocol. The backend and frontend must
be upgraded together: protocol v2 does not talk to a v1 client or server. Data stays correct while
old tabs are open, because queries are still plain HTTP, but those tabs get no live updates until
they are reloaded.

The main change is who knows what a query depends on. In 0.2.0 the frontend mapped topics to query
keys and the server checked access to each topic. Now the query's own response reports its tags in a
signed token, so both the mapping and the access policy go away.

## 1. Swap the packages

| 0.2.0 | Budstikke |
| --- | --- |
| `io.github.khopland.ssequerybridge:sse-query-bridge-spring-boot-starter` | `io.github.khopland.budstikke:budstikke-spring-boot-starter` |
| `io.github.khopland.ssequerybridge:sse-query-bridge-redis` | `io.github.khopland.budstikke:budstikke-redis` |
| `@khopland/sse-query-bridge` | `@khopland/budstikke` |
| `@khopland/sse-query-bridge-tanstack` | `@khopland/budstikke-tanstack` |

Remove the old packages rather than running both side by side.

## 2. Report reads and invalidate tags

Topics become tags. The naming rules are the same, so existing names can stay.

```java
// Before
@GetMapping("/api/orders")
List<Order> orders() { return repo.orders(); }

updateNotifier.invalidate("tenant:acme/orders");
```

```java
// After
@GetMapping("/api/orders")
List<Order> orders() {
    live.reads("tenant:acme/orders");   // new: every live query says what it read
    return repo.orders();
}

live.invalidate("tenant:acme/orders");
```

`Live.invalidate` still publishes after commit when it is called inside a transaction.

A query that never calls `reads` keeps working but gets no live updates, so check every endpoint that
the frontend used to register a topic for.

## 3. Delete the access policy

Remove your `TopicAccessPolicy` bean. A browser can subscribe to a tag only with a token from a query
response it received, so the query endpoint's own authorization is the check. If one user name
does not identify one set of permissions, for example when a user can switch tenant, declare a
`LiveSubjectResolver` bean. See [Security](../SECURITY.md).

## 4. Update the frontend

```ts
// Before
const bridge = createTanStackBridge(new SseQueryBridgeClient(), queryClient);
useEffect(() => {
  const registration = bridge.register({ topic: "tenant:acme/orders", queryKey: ["orders"] });
  return () => registration.dispose();
}, []);
useQuery({ queryKey: ["orders"], queryFn: () => fetch("/api/orders").then((r) => r.json()) });
```

```ts
// After
const liveQueries = createLiveQueries(createLive(), queryClient);
useQuery(liveQueries.query<Order[]>(["orders"], "/api/orders"));
```

Send mutations through `liveQueries.fetch` to make the tab that wrote refetch at once.

## 5. Update the deployment

| 0.2.0 | Budstikke |
| --- | --- |
| `sse-query-bridge.*` | `budstikke.*` |
| `sse-query-bridge.endpoint`, default `/sse-query-bridge/events` | `budstikke.endpoint`, default `/budstikke/live` |
| `sse-query-bridge.max-topics-per-connection` | `budstikke.max-tags-per-stream` (default 1,024), `max-tokens-per-stream`, `max-tags-per-token` |
| `sse-query-bridge.max-request-target-bytes` | `budstikke.max-request-bytes`, for the request body |
| `sse-query-bridge.queue-capacity`, `max-event-bytes` | Removed |
| `sse-query-bridge.redis.channel`, default `sse-query-bridge:invalidations` | `budstikke.redis.channel`, default `budstikke:invalidations` |
| Metrics `sse.query.bridge.*` | `budstikke.*`, with [different names](operations.md#metrics) |

- **More than one node:** set `budstikke.secret` to the same value, at least 32 bytes, on all of them.
- **The stream is now a `POST`:** update proxy and Spring Security rules that matched the old `GET`
  path. If CSRF protection covers every `POST`, pass the token through `createLive({ headers })`.
- **Proxies:** response buffering must stay off for the new path. See [Operations](operations.md).
