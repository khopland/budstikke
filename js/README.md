# SSE Query Bridge frontend packages

The frontend is a pnpm workspace with three small, independently publishable packages:

- `@khopland/sse-query-bridge` owns the same-origin `EventSource` and reference-counts exact topics.
- `@khopland/sse-query-bridge-tanstack` maps topics to TanStack Query invalidations.
- `@khopland/sse-query-bridge-react` registers page/component topics with a React hook.

```ts
import { SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { createTanStackBridge } from "@khopland/sse-query-bridge-tanstack";

const events = new SseQueryBridgeClient();
const bridge = createTanStackBridge(events, queryClient);

bridge.registerTopics(["orders", "order-detail"]);
// Or subscribe globally, without a topic query parameter:
const globalRegistration = bridge.registerAll();
```

The server sends TanStack keys directly as JSON arrays, for example
`{"id":"42","topic":"orders","queryKeys":[["orders"],["orders",42]],"occurredAt":"2026-01-01T00:00:00Z"}`.

A mounted page can independently declare its topics:

```tsx
useSseQueryBridgeTopics(events, ["orders", "order-detail"]);
```

Run `pnpm install`, then `pnpm build`, `pnpm typecheck`, and `pnpm test` from this directory.
