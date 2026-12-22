import type { QueryClient, QueryFunction, QueryFunctionContext, QueryKey } from "@tanstack/query-core";
import { readInvalidated, readLiveToken, type Live, type LiveToken } from "@khopland/budstikke";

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
  /**
   * Records a token for a query whose function does its own fetching. Pass `since`, a
   * `live.mark()` taken before the request was sent, so a refetch can reuse the open stream.
   */
  track(queryKey: QueryKey, token: LiveToken | undefined, since?: number): void;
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
  /** Set while the token is watched, which is while the query has observers. */
  release: (() => void) | undefined;
}

/**
 * Connects a `Live` client to a TanStack `QueryClient`: each query watches the token from its
 * latest response while something observes the query, and invalidated tags invalidate exactly the
 * queries whose token named them. A query that loses its last observer stops watching; when it is
 * observed again its token is watched again and caught up by the server.
 */
export function createLiveQueries(live: Live, queryClient: QueryClient, options: LiveQueriesOptions = {}): LiveQueries {
  const fetchImpl = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
  const cache = queryClient.getQueryCache();
  const byHash = new Map<string, Tracked>();
  const byTag = new Map<string, Set<string>>();
  /** Queries invalidated during a fetch that TanStack Query lets finish; its result may predate the write. */
  const staleOnArrival = new Set<string>();
  let disposed = false;

  const observed = (hash: string) => (cache.get(hash)?.getObserversCount() ?? 0) > 0;

  const watch = (tracked: Tracked, since?: number) => {
    if (!tracked.release) tracked.release = live.watch(tracked.token, since === undefined ? undefined : { since });
  };

  const unwatch = (tracked: Tracked) => {
    const release = tracked.release;
    tracked.release = undefined;
    release?.();
  };

  const untrack = (hash: string) => {
    const tracked = byHash.get(hash);
    if (!tracked) return;
    byHash.delete(hash);
    unwatch(tracked);
    for (const tag of tracked.token.tags) {
      const hashes = byTag.get(tag);
      hashes?.delete(hash);
      if (hashes && !hashes.size) byTag.delete(tag);
    }
  };

  const trackHash = (hash: string, token: LiveToken | undefined, since?: number) => {
    if (disposed) return;
    if (byHash.get(hash)?.token.token === token?.token) return;
    // Watch the new token before releasing the old one, so the stream never drops shared tags in between.
    const tracked: Tracked | undefined = token ? { token, release: undefined } : undefined;
    if (tracked && observed(hash)) watch(tracked, since);
    untrack(hash);
    if (!tracked) return;
    byHash.set(hash, tracked);
    for (const tag of tracked.token.tags) {
      let hashes = byTag.get(tag);
      if (!hashes) byTag.set(tag, (hashes = new Set()));
      hashes.add(hash);
    }
  };

  const invalidateHashes = (hashes: ReadonlySet<string>) =>
    void queryClient.invalidateQueries({ predicate: (query) => hashes.has(query.queryHash) });

  /**
   * Whether invalidating the query leaves its running fetch alone. Only an active query that already
   * has data is fetched anew; for the others the running fetch would clear the invalidation when it succeeds.
   */
  const keepsFetching = (hash: string) => {
    const query = cache.get(hash);
    return query !== undefined && query.state.fetchStatus !== "idle" && (query.state.data === undefined || !query.isActive());
  };

  const track = (queryKey: QueryKey, token: LiveToken | undefined, since?: number) => {
    const query = cache.find({ queryKey, exact: true });
    if (query) trackHash(query.queryHash, token, since);
  };

  const unsubscribeCache = cache.subscribe((event) => {
    const hash = event.query.queryHash;
    if (event.type === "removed") {
      staleOnArrival.delete(hash);
      untrack(hash);
    } else if (event.type === "updated") {
      const { action } = event;
      // A manual success is setQueryData, which does not end the fetch.
      const settled = action.type === "error" || (action.type === "success" && !action.manual);
      if (!settled || !staleOnArrival.delete(hash) || action.type === "error") return;
      // Let TanStack Query finish the settled fetch before it starts the next one.
      queueMicrotask(() => {
        if (!disposed) invalidateHashes(new Set([hash]));
      });
    } else if (event.type === "observerAdded") {
      const tracked = byHash.get(hash);
      if (tracked && !disposed) watch(tracked);
    } else if (event.type === "observerRemoved" && !observed(hash)) {
      const tracked = byHash.get(hash);
      if (tracked) unwatch(tracked);
    }
  });
  const unsubscribeLive = live.onInvalidate((tags) => {
    const hashes = new Set<string>();
    for (const tag of tags) for (const hash of byTag.get(tag) ?? []) hashes.add(hash);
    if (!hashes.size) return;
    for (const hash of hashes) if (keepsFetching(hash)) staleOnArrival.add(hash);
    invalidateHashes(hashes);
  });

  const queryFn: LiveQueries["queryFn"] = (fetcher, parse = (response) => response.json()) => async (context) => {
    const since = live.mark();
    const response = await fetcher(context);
    if (!response.ok) throw new LiveHttpError(response);
    track(context.queryKey, readLiveToken(response), since);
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
      staleOnArrival.clear();
      for (const hash of [...byHash.keys()]) untrack(hash);
    },
  };
}
