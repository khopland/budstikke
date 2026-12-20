# Quickstart

> v0.2.0 is the latest public release and remains experimental. Package APIs and configuration may
> change in a later 0.x minor before v1.

## Install the latest experimental release

Add the Spring MVC starter from Maven Central:

```xml
<dependency>
  <groupId>io.github.khopland.ssequerybridge</groupId>
  <artifactId>sse-query-bridge-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

For multi-instance delivery, also add `sse-query-bridge-redis` at the same version. Install the
browser client and TanStack Query adapter from npm:

```bash
pnpm add @khopland/sse-query-bridge@0.2.0 \
  @khopland/sse-query-bridge-tanstack@0.2.0
```

## Validate a fresh checkout

Requirements: JDK 21, Node.js 22.18 or newer, and Corepack. Run these commands from the repository
root; the Maven wrapper and `packageManager` field pin the package managers.

```bash
git clone https://github.com/khopland/sse-query-bridge.git
cd sse-query-bridge
./mvnw --batch-mode --no-transfer-progress -f java/pom.xml verify -Pwith-examples
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm check:api
corepack pnpm typecheck
corepack pnpm test
corepack pnpm check:packages
```

## Run the simple in-memory example

The smallest example needs no Redis or Docker. Follow the two-terminal instructions in
[`examples/simple-mvc-in-memory`](../examples/simple-mvc-in-memory/README.md).

## Run the two-instance Redis example

This example additionally requires Docker Compose. From the repository root, run:

```bash
./examples/redis/run-demo.sh
```

Open <http://localhost:5173>. Switch between the backend instances with the selector, then add or
toggle a todo. Redis fans the invalidation out to both servers and the selected server's SSE
connection causes the `["todos"]` query to refetch. Press Ctrl-C to stop the apps and Redis.

## Current integration shape

The Spring application will publish an exact topic after its source-of-truth transaction commits:

```java
updateNotifier.invalidate("tenant:acme/orders");
```

The browser client will register only topics needed by the current UI. The TanStack adapter, not
the backend, maps each topic to a query key:

```ts
const client = new SseQueryBridgeClient()
const bridge = createTanStackBridge(client, queryClient)
const registration = bridge.register({ topic: "tenant:acme/orders", queryKey: ["orders"] })

// On unmount:
registration.dispose()
```

Use same-origin cookies for authentication and protect the endpoint in the host application's
Spring Security configuration. The starter's default `TopicAccessPolicy` is intentionally
permissive; provide a custom bean when access differs by topic. On each initial connection or
reconnect, the server sends `ready`; the client must then mark all active mappings stale or refetch
them. See the [protocol](protocol-v1.md), [security](../SECURITY.md), and
[operations](operations.md) guides before deployment.

Do not treat an invalidation as a change record. Events can be lost or duplicated and are never
replayed; normal HTTP queries supply current data.
