# @khopland/sse-query-bridge-tanstack

TanStack Query 5 adapter for `@khopland/sse-query-bridge`. The frontend owns each exact-topic to
query-key mapping.

```bash
pnpm add @khopland/sse-query-bridge @khopland/sse-query-bridge-tanstack @tanstack/query-core
```

```ts
import { SseQueryBridgeClient } from "@khopland/sse-query-bridge"
import { createTanStackBridge } from "@khopland/sse-query-bridge-tanstack"
import { QueryClient } from "@tanstack/query-core"

const queryClient = new QueryClient()
const client = new SseQueryBridgeClient()
const bridge = createTanStackBridge(client, queryClient)
const registration = bridge.register({
  topic: "tenant:acme/orders",
  queryKey: ["orders"],
})

// When this mapping is no longer active:
registration.dispose()

// When the application is shutting down:
bridge.dispose()
client.close()
```

Invalidations use exact TanStack Query matching. A new or re-established SSE connection invalidates
all active mappings once so normal HTTP queries can repair missed live events.
