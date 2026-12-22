# Budstikke

A *budstikke* was the wooden baton passed from farm to farm in old Norway to carry a short message
to everyone it concerned.

Live HTTP queries for Spring MVC and TanStack Query. A query response says which **tags** it read,
the browser subscribes to them over one Server-Sent Events stream, and a write that invalidates a
tag makes every query that read it refetch. It works like a small version of Convex's live
queries, but keeps your existing endpoints, database and auth: HTTP stays the source of truth, and
the stream only ever says "refetch".

> **Status:** experimental. APIs may change in minor releases before 1.0. Coming from SSE Query Bridge
> 0.2.0? See the [migration guide](docs/migrating-from-sse-query-bridge.md).

![Two browser tabs side by side: a todo added or ticked in one tab appears in the other at once.](docs/images/two-tabs.gif)

```java
@GetMapping("/api/lists/{id}/todos")
List<Todo> todos(@PathVariable long id) {
    live.reads("list:" + id);              // Live-Tags + signed Live-Token response headers
    return repo.todos(id);
}

@PostMapping("/api/lists/{id}/todos") @Transactional
Todo add(@PathVariable long id, @RequestBody NewTodo body) {
    var todo = repo.insert(id, body);
    live.invalidate("list:" + id);         // published to every node after commit
    return todo;
}
```

```ts
const live = createLive();
const liveQueries = createLiveQueries(live, queryClient);

useQuery(liveQueries.query(["todos", id], `/api/lists/${id}/todos`)); // stays fresh by itself
await liveQueries.fetch(`/api/lists/${id}/todos`, { method: "POST", body }); // this tab refetches at once
```

No topic-to-query-key mapping and no access policy to write. Tokens are signed for the current
user, so a browser can subscribe to a tag only if a query it was allowed to run reported it. A write
that lands between a query's read and its subscription is caught up, not lost.

## When to use it

| | What you add | Writes the browser hears about | Better choice when |
| --- | --- | --- | --- |
| **Budstikke** | A line in each query and each write | Those that call `invalidate` | You have Spring MVC and TanStack Query and want pages to stay fresh |
| Polling | A refetch interval | All of them, up to one interval late | A delay is fine and the queries are cheap |
| WebSockets or your own SSE | Message types, routing, authorization and reconnect handling | Those you send | You need to push data or talk both ways, as in chat or shared editing |
| Convex | Its database and server functions, in place of yours | All of them, tracked for you | You are starting fresh and can build on its platform |

Budstikke does not see writes that skip your application, such as a manual SQL update, unless
something calls `invalidate` for them. Every invalidation costs one refetch per open query that read
the tag, so it does not suit data that changes many times a second.

## Start here

- [Quickstart](docs/quickstart.md): install, wire up, and run the examples
- [Migrating from SSE Query Bridge](docs/migrating-from-sse-query-bridge.md): what changed since 0.2.0
- [Protocol v2](docs/protocol-v2.md): headers, tokens, catch-up and stream events
- [Tag design](docs/tags.md): choose what a query depends on
- [Custom buses](docs/custom-buses.md): carry invalidations between nodes over your own transport
- [Security](SECURITY.md): deployment requirements and vulnerability reporting
- [Operations](docs/operations.md): proxies, multiple nodes, limits and metrics
- [Compatibility](docs/compatibility.md): the runtime matrix exercised in CI
- [Contributing](CONTRIBUTING.md): local checks and change rules

## Repository layout

- `java/budstikke-core`: transport-neutral engine (`LiveHub`, tag tokens, catch-up, the `LiveBus` contract)
- `java/budstikke-spring-boot-starter`: the `Live` bean, the stream endpoint and auto-configuration
- `java/budstikke-redis`: Redis Pub/Sub bus for multi-node deployments
- `java/budstikke-postgres`: Postgres `LISTEN`/`NOTIFY` bus for multi-node deployments
- `js/packages/core`: framework-free browser client (`createLive`)
- `js/packages/tanstack-query`: TanStack Query adapter (`createLiveQueries`)
- `loadtest`: self-checking load test, for Docker or Kubernetes
- `examples/simple-mvc-in-memory`: single-node Spring MVC + React example
- `examples/redis`: Redis-backed, two-node Spring MVC + React example

## Build the current workspace

Requirements: JDK 21, Node.js 22.18 or newer, and Corepack. The repository pins Maven through its
wrapper and pnpm through `packageManager`.

```bash
./mvnw --batch-mode --no-transfer-progress -f java/pom.xml verify -Pwith-examples
```

```bash
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm check:api
corepack pnpm typecheck
corepack pnpm test
corepack pnpm check:packages
```

The project is licensed under [Apache-2.0](LICENSE).
