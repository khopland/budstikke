# SSE Query Bridge frontend packages

The frontend is a pnpm workspace with two small, independently publishable packages:

- `@khopland/sse-query-bridge` owns the same-origin `EventSource` and reference-counts exact topics.
- `@khopland/sse-query-bridge-tanstack` maps topics to TanStack Query invalidations.

```ts
import { SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { createTanStackBridge } from "@khopland/sse-query-bridge-tanstack";

const events = new SseQueryBridgeClient();
const bridge = createTanStackBridge(events, queryClient);

const registration = bridge.register({
  topic: "orders",
  queryKey: ["orders"],
});

// Dispose when the query is no longer active.
registration.dispose();
```

The server sends versioned topics, never frontend cache keys. The adapter owns the local
topic-to-query-key mapping. Every connection or reconnection emits `ready`, causing the adapter to
invalidate all active mappings once so a missed live event cannot leave them stale indefinitely.

Run `pnpm install`, then `pnpm build`, `pnpm typecheck`, `pnpm test`, and
`pnpm check:packages` from this directory.
