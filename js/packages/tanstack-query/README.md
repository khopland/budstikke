# @khopland/budstikke-tanstack

TanStack Query adapter for Budstikke. Each query watches the token from its latest response;
an invalidated tag invalidates exactly the queries whose token named it.

```bash
pnpm add @khopland/budstikke @khopland/budstikke-tanstack
```

```ts
import { createLive } from "@khopland/budstikke"
import { createLiveQueries } from "@khopland/budstikke-tanstack"

const live = createLive()
const liveQueries = createLiveQueries(live, queryClient)

useQuery(liveQueries.query<Order[]>(["orders"], "/api/orders"))

// Your own fetcher: return the Response.
useQuery({ queryKey: ["order", id], queryFn: liveQueries.queryFn(({ signal }) => fetch(`/api/orders/${id}`, { signal })) })

// Mutations apply Live-Invalidated at once.
await liveQueries.fetch("/api/orders", { method: "POST", body })
```

A query's token is watched while something observes the query, such as a mounted `useQuery`. When
the query is observed again, its token is watched again and the server catches it up. Refetches
that read the same tags reuse the open stream. Custom `queryKeyHashFn`s are not supported.

## One token per query

A query keeps one token: the one from its latest response. This matters when a query makes several
requests:

- **Several requests in one query function:** only the last response's tags are watched. Make one
  query per request, or one endpoint that reads everything.
- **Infinite queries:** only the last fetched page's tags are watched. Have every page read the same
  collection tag, such as `orders`, rather than tags of its own.
