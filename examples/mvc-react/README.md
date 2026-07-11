# MVC + React showcase

This example demonstrates the complete in-memory development path:

1. A Spring MVC mutation calls `UpdateNotifier.invalidate("todos", QueryKey.of("todos"))`.
2. The starter publishes a named `invalidate` SSE event on the exact `todos` topic.
3. The React page registers that topic while mounted.
4. The TanStack adapter invalidates `["todos"]`, causing both open tabs to refetch.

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
corepack pnpm install
corepack pnpm -r build
corepack pnpm --filter sse-query-bridge-example-frontend dev
```

The recursive build creates and validates the published `dist` entry points for all three bridge
packages before Vite starts. The Vite development configuration also aliases those packages to their
TypeScript sources, enabling hot reload while working on the library and example together.

Open <http://localhost:5173> in two tabs and add or toggle a todo.

Vite proxies `/api` and `/sse-query-bridge` to Spring Boot, so the browser uses a same-origin
`EventSource`. The backend defaults to `sse-query-bridge.provider=memory`; use the Redis module and
set the provider to `redis` when demonstrating multiple backend instances.
