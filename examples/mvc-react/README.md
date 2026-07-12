# MVC + React showcase

This example demonstrates the complete in-memory development path:

1. A Spring MVC mutation calls `UpdateNotifier.invalidate("todos")` after changing the source data.
2. The starter publishes a named `invalidate` SSE event on the exact `todos` topic.
3. The React page registers `{ topic: "todos", queryKey: ["todos"] }` while mounted.
4. The TanStack adapter invalidates that exact query, causing both open tabs to refetch.

## Run it

Terminal one:

```bash
cd java
mvn install -DskipTests
cd ../examples/mvc-react/backend
mvn spring-boot:run
```

Terminal two:

```bash
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm --filter sse-query-bridge-example-frontend dev
```

The Vite development configuration aliases the two bridge packages to their TypeScript sources, so
the example works from a clean checkout without publishing or building package artifacts first.

Open <http://localhost:5173> in two tabs and add or toggle a todo.

Vite proxies `/api` and `/sse-query-bridge` to Spring Boot, so the browser uses a same-origin
`EventSource`. The backend defaults to `sse-query-bridge.provider=memory`; use the Redis module and
set the provider to `redis` when demonstrating multiple backend instances.
