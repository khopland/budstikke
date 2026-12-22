import { QueryClient, QueryObserver } from "@tanstack/query-core";
import type { InvalidateListener, Live, LiveToken, WatchOptions } from "@khopland/budstikke";
import type { QueryKey } from "@tanstack/query-core";
import { afterEach, describe, expect, it, vi } from "vitest";
import { createLiveQueries, LiveHttpError } from "./index.js";

function fakeLive() {
  const watched = new Map<string, number>();
  const sinces: (number | undefined)[] = [];
  const listeners = new Set<InvalidateListener>();
  let mark = 0;
  const live: Live = {
    state: "live",
    mark: () => ++mark,
    watch(token: LiveToken, options?: WatchOptions) {
      sinces.push(options?.since);
      watched.set(token.token, (watched.get(token.token) ?? 0) + 1);
      let active = true;
      return () => {
        if (!active) return;
        active = false;
        const count = watched.get(token.token)! - 1;
        if (count) watched.set(token.token, count);
        else watched.delete(token.token);
      };
    },
    onInvalidate(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    onStateChange: () => () => {},
    invalidate(tags) {
      for (const listener of listeners) listener(tags);
    },
    close: () => {},
  };
  return { live, watched, listeners, sinces };
}

/** Keeps a query observed, as a mounted component does, without refetching it. */
function observe(queryClient: QueryClient, queryKey: QueryKey) {
  return new QueryObserver(queryClient, { queryKey, enabled: false }).subscribe(() => {});
}

function response(body: unknown, headers: Record<string, string> = {}, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", ...headers } });
}

/** A server whose responses carry a new token on every read, like the real one. */
function fakeApi() {
  let version = 0;
  const reads = new Map<string, number>();
  const fetch = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input);
    reads.set(url, (reads.get(url) ?? 0) + 1);
    const tag = url.split("/").at(-1)!;
    return response({ url, read: reads.get(url) }, { "Live-Tags": `${tag} shared`, "Live-Token": `${tag}#${++version}` });
  });
  return { fetch: fetch as unknown as typeof globalThis.fetch, reads, calls: fetch };
}

describe("createLiveQueries", () => {
  const clients: QueryClient[] = [];
  afterEach(() => clients.splice(0).forEach((client) => client.clear()));

  function setup() {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    clients.push(queryClient);
    const { live, watched, listeners, sinces } = fakeLive();
    const api = fakeApi();
    const liveQueries = createLiveQueries(live, queryClient, { fetch: api.fetch });
    return { queryClient, live, watched, listeners, sinces, api, liveQueries };
  }

  it("watches the token of each query's latest response and refetches on its tags", async () => {
    const { queryClient, live, watched, api, liveQueries } = setup();
    const observer = new QueryObserver(queryClient, liveQueries.query(["list", 1], "/api/list:1"));
    const unsubscribe = observer.subscribe(() => {});
    await vi.waitFor(() => expect(observer.getCurrentResult().data).toEqual({ url: "/api/list:1", read: 1 }));
    expect([...watched.keys()]).toEqual(["list:1#1"]);

    live.invalidate(["list:2"]);
    live.invalidate(["list:1"]);
    await vi.waitFor(() => expect(observer.getCurrentResult().data).toEqual({ url: "/api/list:1", read: 2 }));
    expect(api.reads.get("/api/list:1")).toBe(2);
    expect([...watched.keys()]).toEqual(["list:1#2"]);
    unsubscribe();
  });

  /** Responses whose headers arrive at once and whose body arrives when the test finishes it. */
  function slowBodies(liveQueries: ReturnType<typeof setup>["liveQueries"]) {
    const finish: ((body: string) => void)[] = [];
    const queryFn = liveQueries.queryFn<string>(async () => {
      const token = `a#${finish.length + 1}`;
      return new Response(new ReadableStream({
        start: (controller) => void finish.push((body) => {
          controller.enqueue(new TextEncoder().encode(body));
          controller.close();
        }),
      }), { headers: { "Live-Tags": "a", "Live-Token": token } });
    }, (response) => response.text());
    return { queryFn, finish };
  }

  it("refetches once after a first load that an invalidation overtook", async () => {
    const { queryClient, live, watched, liveQueries } = setup();
    const { queryFn, finish } = slowBodies(liveQueries);
    const observer = new QueryObserver(queryClient, { queryKey: ["a"], queryFn });
    const unsubscribe = observer.subscribe(() => {});
    await vi.waitFor(() => expect(watched.size).toBe(1));

    live.invalidate(["a"]);
    live.invalidate(["a"]);
    expect(finish).toHaveLength(1);
    finish[0]!("before the write");
    await vi.waitFor(() => expect(finish).toHaveLength(2));
    finish[1]!("after the write");
    await vi.waitFor(() => expect(observer.getCurrentResult().data).toBe("after the write"));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(finish).toHaveLength(2);
    expect(observer.getCurrentResult().fetchStatus).toBe("idle");
    unsubscribe();
  });

  it("keeps the invalidation when it overtakes the fetch of an unobserved query", async () => {
    const { queryClient, live, liveQueries } = setup();
    const { queryFn, finish } = slowBodies(liveQueries);
    const load = queryClient.fetchQuery({ queryKey: ["a"], queryFn });
    await vi.waitFor(() => expect(finish).toHaveLength(1));
    await new Promise((resolve) => setTimeout(resolve, 0)); // the headers are read

    live.invalidate(["a"]);
    finish[0]!("before the write");
    await load;
    await vi.waitFor(() => expect(queryClient.getQueryState(["a"])?.isInvalidated).toBe(true));
    expect(finish).toHaveLength(1);
  });

  it("invalidates only queries whose token named the tag, including inactive ones", async () => {
    const { queryClient, live, liveQueries } = setup();
    await queryClient.fetchQuery(liveQueries.query(["a"], "/api/a"));
    await queryClient.fetchQuery(liveQueries.query(["b"], "/api/b"));

    live.invalidate(["a"]);
    expect(queryClient.getQueryState(["a"])?.isInvalidated).toBe(true);
    expect(queryClient.getQueryState(["b"])?.isInvalidated).toBe(false);

    live.invalidate(["shared"]);
    expect(queryClient.getQueryState(["b"])?.isInvalidated).toBe(true);
  });

  it("watches a token only while its query is observed, with the request's mark", async () => {
    const { queryClient, watched, sinces, liveQueries } = setup();
    await queryClient.fetchQuery(liveQueries.query(["a"], "/api/a"));
    expect(watched.size).toBe(0);

    const stop = observe(queryClient, ["a"]);
    expect([...watched.keys()]).toEqual(["a#1"]);
    expect(sinces).toEqual([undefined]); // an old response: the server must catch it up
    stop();
    expect(watched.size).toBe(0);

    const again = observe(queryClient, ["a"]);
    await queryClient.fetchQuery({ ...liveQueries.query(["a"], "/api/a"), staleTime: 0 });
    expect([...watched.keys()]).toEqual(["a#2"]);
    expect(sinces.at(-1)).toEqual(expect.any(Number)); // a refetch can reuse the open stream
    again();
  });

  it("releases tokens when queries leave the cache and on dispose", async () => {
    const { queryClient, watched, listeners, liveQueries } = setup();
    await queryClient.fetchQuery(liveQueries.query(["a"], "/api/a"));
    await queryClient.fetchQuery(liveQueries.query(["b"], "/api/b"));
    observe(queryClient, ["a"]);
    observe(queryClient, ["b"]);
    expect(watched.size).toBe(2);

    queryClient.removeQueries({ queryKey: ["a"] });
    expect([...watched.keys()]).toEqual(["b#2"]);

    liveQueries.dispose();
    liveQueries.dispose();
    expect(watched.size).toBe(0);
    expect(listeners.size).toBe(0);
  });

  it("stops watching when a later response has no token", async () => {
    const { queryClient, watched, liveQueries } = setup();
    let live = true;
    const queryFn = liveQueries.queryFn(async () =>
      response("x", live ? { "Live-Tags": "a", "Live-Token": "a#1" } : {}));
    await queryClient.fetchQuery({ queryKey: ["a"], queryFn });
    observe(queryClient, ["a"]);
    expect(watched.size).toBe(1);

    live = false;
    await queryClient.fetchQuery({ queryKey: ["a"], queryFn, staleTime: 0 });
    expect(watched.size).toBe(0);
  });

  it("throws LiveHttpError for failed responses without tracking", async () => {
    const { queryClient, watched, liveQueries } = setup();
    const queryFn = liveQueries.queryFn(async () => response({}, { "Live-Tags": "a", "Live-Token": "t" }, 500));
    const failure = await queryClient.fetchQuery({ queryKey: ["a"], queryFn }).catch((error: unknown) => error);
    expect(failure).toBeInstanceOf(LiveHttpError);
    expect((failure as LiveHttpError).status).toBe(500);
    expect(watched.size).toBe(0);
  });

  it("fetch applies Live-Invalidated from mutation responses at once", async () => {
    const queryClient = new QueryClient();
    clients.push(queryClient);
    const { live } = fakeLive();
    const wired = createLiveQueries(live, queryClient, {
      fetch: (async (input: RequestInfo | URL) => String(input) === "/api/a"
        ? response({}, { "Live-Tags": "a", "Live-Token": "a#9" })
        : response("ok", { "Live-Invalidated": "a" })) as typeof fetch,
    });
    await queryClient.fetchQuery({ ...wired.query(["a"], "/api/a"), staleTime: 0 });
    const result = await wired.fetch("/api/a/items", { method: "POST" });
    expect(await result.json()).toBe("ok");
    expect(queryClient.getQueryState(["a"])?.isInvalidated).toBe(true);
    wired.dispose();
  });

  it("track records tokens for query functions that fetch on their own", async () => {
    const { queryClient, watched, live, liveQueries } = setup();
    await queryClient.fetchQuery({
      queryKey: ["custom"],
      queryFn: async () => {
        queueMicrotask(() => liveQueries.track(["custom"], { tags: ["custom"], token: "c#1" }));
        return "value";
      },
    });
    await Promise.resolve();
    observe(queryClient, ["custom"]);
    expect([...watched.keys()]).toEqual(["c#1"]);
    live.invalidate(["custom"]);
    expect(queryClient.getQueryState(["custom"])?.isInvalidated).toBe(true);
  });
});
