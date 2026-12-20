# @khopland/sse-query-bridge-tanstack

TanStack Query adapter for SSE Query Bridge. Each query watches the token from its latest response;
an invalidated tag invalidates exactly the queries whose token named it.

```bash
pnpm add @khopland/sse-query-bridge @khopland/sse-query-bridge-tanstack
```

```ts
import { createLive } from "@khopland/sse-query-bridge"
import { createLiveQueries } from "@khopland/sse-query-bridge-tanstack"

const live = createLive()
const liveQueries = createLiveQueries(live, queryClient)

useQuery(liveQueries.query<Order[]>(["orders"], "/api/orders"))

// Your own fetcher: return the Response.
useQuery({ queryKey: ["order", id], queryFn: liveQueries.queryFn(({ signal }) => fetch(`/api/orders/${id}`, { signal })) })

// Mutations apply Live-Invalidated at once.
await liveQueries.fetch("/api/orders", { method: "POST", body })
```

Tokens are released when queries leave the cache. Custom `queryKeyHashFn`s are not supported.
