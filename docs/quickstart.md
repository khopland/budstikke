# Quickstart

> Upgrading from SSE Query Bridge 0.2.0? See
> [the migration guide](migrating-from-sse-query-bridge.md).

## Backend

Add the Spring MVC starter (and `budstikke-redis` or `budstikke-postgres` for more
than one node):

```xml
<dependency>
  <groupId>io.github.khopland.budstikke</groupId>
  <artifactId>budstikke-spring-boot-starter</artifactId>
  <version>0.4.0</version>
</dependency>
```

Inject `Live`. In a query handler, say what the response reads; in a write, say what changed:

```java
@RestController
class TodoController {
    private final Live live;
    private final TodoRepository repo;

    TodoController(Live live, TodoRepository repo) { this.live = live; this.repo = repo; }

    @GetMapping("/api/lists/{id}/todos")
    List<Todo> todos(@PathVariable long id) {
        live.reads("list:" + id);
        return repo.todos(id);
    }

    @PostMapping("/api/lists/{id}/todos")
    @Transactional
    Todo add(@PathVariable long id, @RequestBody NewTodo body) {
        var todo = repo.insert(id, body);
        live.invalidate("list:" + id);
        return todo;
    }
}
```

- `reads` sets the `Live-Tags` and `Live-Token` response headers. Call it before the body is written
  (anywhere in the handler is fine). Calls accumulate.
- `invalidate` inside a transaction publishes once, after commit, and nothing on rollback. Outside a
  transaction it publishes at once. It works from
  `@TransactionalEventListener` methods too. It also sets `Live-Invalidated` so the calling tab refetches
  without waiting for the stream.
- The stream endpoint is `POST /budstikke/live`. Protect it like any other authenticated
  endpoint.

A single node needs no configuration. With more than one node, select a bus and share a secret:

```yaml
budstikke:
  provider: redis               # or postgres, which uses the application's DataSource settings
  secret: ${BUDSTIKKE_SECRET}   # at least 32 bytes, the same on every node
```

## Frontend

```bash
pnpm add @khopland/budstikke @khopland/budstikke-tanstack
```

```ts
import { QueryClient } from "@tanstack/react-query";
import { createLive } from "@khopland/budstikke";
import { createLiveQueries } from "@khopland/budstikke-tanstack";

const queryClient = new QueryClient();
const live = createLive();
const liveQueries = createLiveQueries(live, queryClient);

// A live JSON query:
useQuery(liveQueries.query<Todo[]>(["todos", id], `/api/lists/${id}/todos`));

// Your own query function: return the Response, the adapter does the rest.
useQuery({
  queryKey: ["todos", id],
  queryFn: liveQueries.queryFn<Todo[]>(({ signal }) => api.get(`/lists/${id}/todos`, { signal })),
});

// Mutations: Live-Invalidated in the response invalidates this tab's queries at once.
await liveQueries.fetch(`/api/lists/${id}/todos`, { method: "POST", body });
```

Each observed query watches the token from its latest response, so a query should make one request; see
[one token per query](../js/packages/tanstack-query/README.md#one-token-per-query). When nothing observes the query any
more, its token is released, and the stream closes when nothing is watched. If your app enforces CSRF tokens on every
`POST`, pass them with `createLive({ headers: () => ({ "X-XSRF-TOKEN": token }) })`.

## Run the examples

The smallest example needs no Redis or Docker: follow
[`examples/simple-mvc-in-memory`](../examples/simple-mvc-in-memory/README.md).

The two-node example also needs Docker Compose. From the repository root:

```bash
./examples/redis/run-demo.sh
```

Open <http://localhost:5173> in two tabs, pick a different backend in each, and change a todo.

## Validate a checkout

Requirements: JDK 21, Node.js 22.18 or newer, and Corepack.

```bash
./mvnw --batch-mode --no-transfer-progress -f java/pom.xml install -Pwith-examples
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm check:api
corepack pnpm typecheck
corepack pnpm test
corepack pnpm check:packages
corepack pnpm test:browser   # real-browser test against the in-memory example
```

Before deploying, read the [protocol](protocol-v2.md), [security](../SECURITY.md) and
[operations](operations.md) guides.
