# SSE Query Bridge frontend packages

A pnpm workspace with two small, independently publishable packages:

- `@khopland/sse-query-bridge`: the framework-free browser client. It keeps one stream open that
  follows the tokens being watched.
- `@khopland/sse-query-bridge-tanstack`: connects that client to a TanStack `QueryClient`.

```ts
import { createLive } from "@khopland/sse-query-bridge";
import { createLiveQueries } from "@khopland/sse-query-bridge-tanstack";

const live = createLive();
const liveQueries = createLiveQueries(live, queryClient);

useQuery(liveQueries.query(["orders"], "/api/orders"));
```

The server reports what each query read; the adapter watches each query's latest token and
invalidates exactly the queries whose tags were invalidated. See [protocol v2](../docs/protocol-v2.md).

Run `corepack pnpm install --frozen-lockfile`, then `corepack pnpm build`,
`corepack pnpm check:api`, `corepack pnpm typecheck`, `corepack pnpm test`,
`corepack pnpm check:packages`, and `corepack pnpm check:docs` from this directory.
