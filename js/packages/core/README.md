# @khopland/budstikke

Framework-free browser client for Budstikke protocol v2. It keeps one stream open that
follows the tokens you watch, moves to a new stream before closing the old one, and reconnects with
backoff so the server can catch it up.

```bash
pnpm add @khopland/budstikke
```

```ts
import { createLive, readLiveToken } from "@khopland/budstikke"

const live = createLive({ onError: (error) => console.warn("Live updates", error) })
live.onInvalidate((tags) => console.log("Possibly stale:", tags))

const since = live.mark()                       // before sending the request
const response = await fetch("/api/orders")
const token = readLiveToken(response)           // from Live-Tags + Live-Token
const release = token ? live.watch(token, { since }) : () => {}

// When the data is no longer shown:
release()
```

Most apps use [`@khopland/budstikke-tanstack`](https://www.npmjs.com/package/@khopland/budstikke-tanstack)
instead of calling `watch` directly. The default endpoint is `/budstikke/live`. Use
`headers` to send a CSRF token with the subscribe request.

`since` is optional. With it, a token whose tags the open stream already covers is taken over
without opening a new stream, which is the common case for refetches.
