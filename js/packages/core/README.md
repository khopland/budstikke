# @khopland/sse-query-bridge

Framework-free browser client for SSE Query Bridge protocol v2. It keeps one stream open that
follows the tokens you watch, moves to a new stream before closing the old one, and reconnects with
backoff so the server can catch it up.

```bash
pnpm add @khopland/sse-query-bridge
```

```ts
import { createLive, readLiveToken } from "@khopland/sse-query-bridge"

const live = createLive({ onError: (error) => console.warn("Live updates", error) })
live.onInvalidate((tags) => console.log("Possibly stale:", tags))

const response = await fetch("/api/orders")
const token = readLiveToken(response)           // from Live-Tags + Live-Token
const release = token ? live.watch(token) : () => {}

// When the data is no longer shown:
release()
```

Most apps use [`@khopland/sse-query-bridge-tanstack`](https://www.npmjs.com/package/@khopland/sse-query-bridge-tanstack)
instead of calling `watch` directly. The default endpoint is `/sse-query-bridge/live`. Use
`headers` to send a CSRF token with the subscribe request.
