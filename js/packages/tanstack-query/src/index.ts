import type { QueryClient, QueryFunction, QueryFunctionContext, QueryKey } from "@tanstack/query-core";
import { readInvalidated, readLiveToken, type Live, type LiveToken } from "@khopland/sse-query-bridge";

/** Thrown by live query functions for a non-2xx response. */
export class LiveHttpError extends Error {
  readonly status: number;
  readonly response: Response;

  constructor(response: Response) {
    super(`HTTP ${response.status} ${response.statusText}`.trim());
    this.name = "LiveHttpError";
    this.status = response.status;
    this.response = response;
  }
}

export interface LiveQueriesOptions {
  /** The fetch implementation for {@link LiveQueries.query} and {@link LiveQueries.fetch}. Default `globalThis.fetch`. */
  fetch?: typeof fetch;
}

export interface LiveQueries {
  /**
   * Options for a live JSON query, such as `useQuery(liveQueries.query(["todos", id], url))`.
   * Spread them to add more options.
   */
  query<TData = unknown, TKey extends QueryKey = QueryKey>(
    queryKey: TKey,
    url: string,
    init?: RequestInit,
  ): { queryKey: TKey; queryFn: QueryFunction<TData, TKey> };
  /**
   * Wraps a fetcher that returns a `Response` into a live query function: non-2xx responses throw
   * {@link LiveHttpError}, the `Live-Token` header is watched for the query, and the body is parsed
   * (JSON by default).
   */
  queryFn<TData = unknown, TKey extends QueryKey = QueryKey>(
    fetcher: (context: QueryFunctionContext<TKey>) => Promise<Response>,
    parse?: (response: Response) => Promise<TData>,
  ): QueryFunction<TData, TKey>;
  /** Records a token for a query whose function does its own fetching. */
  track(queryKey: QueryKey, token: LiveToken | undefined): void;
  /**
   * `fetch` for mutations: tags in the response's `Live-Invalidated` header are invalidated right
   * away, before the stream delivers them.
   */
  fetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response>;
  /** Stops watching every query and detaches from the query client. */
  dispose(): void;
}

interface Tracked {
  readonly token: LiveToken;
  readonly release: () => void;
}

/**
 * Connects a `Live` client to a TanStack `QueryClient`: each query watches the token from its
 * latest response, and invalidated tags invalidate exactly the queries whose token named them.
 */
export function createLiveQueries(live: Live, queryClient: QueryClient, options: LiveQueriesOptions = {}): LiveQueries {
  const fetchImpl = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
  const cache = queryClient.getQueryCache();
  const byHash = new Map<string, Tracked>();
  const byTag = new Map<string, Set<string>>();
  let disposed = false;

  const untrack = (hash: string) => {
    const tracked = byHash.get(hash);
    if (!tracked) return;
    byHash.delete(hash);
    tracked.release();
    for (const tag of tracked.token.tags) {
      const hashes = byTag.get(tag);
      hashes?.delete(hash);
      if (hashes && !hashes.size) byTag.delete(tag);
    }
  };

  const trackHash = (hash: string, token: LiveToken | undefined) => {
    if (disposed) return;
    if (byHash.get(hash)?.token.token === token?.token) return;
    // Watch the new token before releasing the old one, so the stream never drops shared tags in between.
    const tracked = token ? { token, release: live.watch(token) } : undefined;
    untrack(hash);
    if (!tracked) return;
    byHash.set(hash, tracked);
    for (const tag of tracked.token.tags) {
      let hashes = byTag.get(tag);
      if (!hashes) byTag.set(tag, (hashes = new Set()));
      hashes.add(hash);
    }
  };

  const track = (queryKey: QueryKey, token: LiveToken | undefined) => {
    const query = cache.find({ queryKey, exact: true });
    if (query) trackHash(query.queryHash, token);
  };

  const unsubscribeCache = cache.subscribe((event) => {
    if (event.type === "removed") untrack(event.query.queryHash);
  });
  const unsubscribeLive = live.onInvalidate((tags) => {
    const hashes = new Set<string>();
    for (const tag of tags) for (const hash of byTag.get(tag) ?? []) hashes.add(hash);
    if (hashes.size) void queryClient.invalidateQueries({ predicate: (query) => hashes.has(query.queryHash) });
  });

  const queryFn: LiveQueries["queryFn"] = (fetcher, parse = (response) => response.json()) => async (context) => {
    const response = await fetcher(context);
    if (!response.ok) throw new LiveHttpError(response);
    track(context.queryKey, readLiveToken(response));
    return parse(response);
  };

  return {
    query: (queryKey, url, init) => ({
      queryKey,
      queryFn: queryFn(({ signal }) => fetchImpl(url, { ...init, signal })),
    }),
    queryFn,
    track,
    async fetch(input, init) {
      const response = await fetchImpl(input, init);
      const tags = readInvalidated(response);
      if (tags.length && !disposed) live.invalidate(tags);
      return response;
    },
    dispose() {
      if (disposed) return;
      disposed = true;
      unsubscribeCache();
      unsubscribeLive();
      for (const hash of [...byHash.keys()]) untrack(hash);
    },
  };
}
