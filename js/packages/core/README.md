# @khopland/sse-query-bridge

Framework-free browser client for receiving exact-topic invalidations over native `EventSource`.

```bash
pnpm add @khopland/sse-query-bridge
```

```ts
import { SseQueryBridgeClient } from "@khopland/sse-query-bridge"

const client = new SseQueryBridgeClient({
  onError: (error) => console.error("Invalidation stream failed", error),
})
const registration = client.registerTopics(["tenant:acme/orders"])
const unsubscribe = client.subscribeEvents((event) => {
  console.log("Possibly stale:", event.topic)
})
const unsubscribeResync = client.subscribeResync((topics) => {
  console.log("Refetch after reconnect:", topics)
})

// On disposal:
registration.dispose()
unsubscribe()
unsubscribeResync()
client.close()
```

The default endpoint is `/sse-query-bridge/events`. Delivery is best effort: events can be lost or
duplicated, and every `ready` event notifies resync listeners. The host application owns endpoint
authentication and authorization; prefer same-origin HTTPS and secure cookies.
