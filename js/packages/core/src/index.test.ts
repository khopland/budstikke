import { readFileSync } from "node:fs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createLive, readInvalidated, readLiveToken, type Live, type LiveOptions, type LiveState } from "./index.js";
import { SseParser } from "./sse.js";

interface Fixtures {
  headers: { name: string; headers: Record<string, string>; liveToken: { tags: string[]; token: string } | null; invalidated: string[] }[];
  streams: { name: string; chunks: string[]; events: [string, string][] }[];
}
const fixtures = JSON.parse(readFileSync(new URL("../../../../protocol/fixtures/v2.json", import.meta.url), "utf8")) as Fixtures;

describe("protocol fixtures", () => {
  for (const fixture of fixtures.headers) {
    it(`reads headers: ${fixture.name}`, () => {
      const headers = new Headers(fixture.headers);
      expect(readLiveToken(headers) ?? null).toEqual(fixture.liveToken);
      expect(readInvalidated(new Response(null, { headers }))).toEqual(fixture.invalidated);
    });
  }

  for (const fixture of fixtures.streams) {
    it(`parses streams: ${fixture.name}`, () => {
      const events: [string, string][] = [];
      const parser = new SseParser((event, data) => events.push([event, data]));
      for (const chunk of fixture.chunks) parser.push(chunk);
      expect(events).toEqual(fixture.events);
    });
  }
});

const encoder = new TextEncoder();
const READY = 'event: ready\ndata: {"v":2,"rejected":0}\n\n';
const invalidate = (...tags: string[]) => `event: invalidate\ndata: ${JSON.stringify({ tags })}\n\n`;
const token = (name: string, ...tags: string[]) => ({ token: name, tags: tags.length ? tags : [name] });

interface FakeStream {
  readonly body: { v: number; covered: string[]; fresh: string[] };
  readonly headers: Record<string, string>;
  readonly signal: AbortSignal;
  send(text: string): void;
  end(): void;
}

function fakeServer(status = 200) {
  const streams: FakeStream[] = [];
  const fetch = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
    let controller!: ReadableStreamDefaultController<Uint8Array>;
    const body = new ReadableStream<Uint8Array>({ start: (value) => { controller = value; } });
    const signal = init!.signal!;
    signal.addEventListener("abort", () => { try { controller.error(signal.reason); } catch { /* closed */ } });
    streams.push({
      body: JSON.parse(init!.body as string),
      headers: init!.headers as Record<string, string>,
      signal,
      send: (text) => controller.enqueue(encoder.encode(text)),
      end: () => controller.close(),
    });
    return new Response(status === 200 ? body : null, { status });
  });
  return { fetch: fetch as unknown as typeof globalThis.fetch, streams, calls: fetch };
}

describe("createLive", () => {
  let live: Live;
  let errors: unknown[];
  let states: LiveState[];
  let invalidated: string[][];

  beforeEach(() => vi.useFakeTimers());
  afterEach(() => {
    live?.close();
    vi.useRealTimers();
  });

  function start(server: ReturnType<typeof fakeServer>, options: LiveOptions = {}) {
    errors = [];
    states = [];
    invalidated = [];
    live = createLive({
      fetch: server.fetch,
      reconnectDelayMs: { min: 100, max: 100 },
      onError: (error) => errors.push(error),
      ...options,
    });
    live.onStateChange((state) => states.push(state));
    live.onInvalidate((tags) => invalidated.push([...tags]));
    return live;
  }

  it("debounces watched tokens into one stream of fresh tokens and delivers invalidations", async () => {
    const server = fakeServer();
    start(server, { headers: () => ({ "X-CSRF": "secret" }) });
    live.watch(token("a"));
    live.watch(token("b"));
    expect(server.streams).toHaveLength(0);

    await vi.advanceTimersByTimeAsync(50);
    expect(server.streams).toHaveLength(1);
    expect(server.streams[0]!.body).toEqual({ v: 2, covered: [], fresh: ["a", "b"] });
    expect(server.streams[0]!.headers).toMatchObject({ "X-CSRF": "secret", "Content-Type": "application/json" });
    expect(live.state).toBe("connecting");

    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);
    expect(live.state).toBe("live");

    server.streams[0]!.send(invalidate("a"));
    await vi.advanceTimersByTimeAsync(0);
    expect(invalidated).toEqual([["a"]]);
    expect(errors).toEqual([]);
  });

  it("moves to a new stream before closing the old one, marking moved tokens covered", async () => {
    const server = fakeServer();
    start(server);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);

    live.watch(token("b"));
    await vi.advanceTimersByTimeAsync(50);
    expect(server.streams[1]!.body).toEqual({ v: 2, covered: ["a"], fresh: ["b"] });

    server.streams[0]!.send(invalidate("a"));
    await vi.advanceTimersByTimeAsync(0);
    expect(invalidated).toEqual([["a"]]);
    expect(server.streams[0]!.signal.aborted).toBe(false);

    server.streams[1]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);
    expect(server.streams[0]!.signal.aborted).toBe(true);
    expect(states).toEqual(["connecting", "live"]);
    expect(errors).toEqual([]);
  });

  it("sends every token fresh after losing a ready stream, with backoff", async () => {
    const server = fakeServer();
    start(server);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);

    server.streams[0]!.end();
    await vi.advanceTimersByTimeAsync(0);
    expect(live.state).toBe("reconnecting");
    expect(errors).toHaveLength(1);

    await vi.advanceTimersByTimeAsync(100);
    expect(server.streams).toHaveLength(2);
    expect(server.streams[1]!.body).toEqual({ v: 2, covered: [], fresh: ["a"] });
    server.streams[1]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);
    expect(live.state).toBe("live");
  });

  it("losing the old stream while moving invalidates the covered claim", async () => {
    const server = fakeServer();
    start(server);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);
    live.watch(token("b"));
    await vi.advanceTimersByTimeAsync(50);
    expect(server.streams[1]!.body.covered).toEqual(["a"]);

    server.streams[0]!.end();
    await vi.advanceTimersByTimeAsync(0);
    expect(server.streams[1]!.signal.aborted).toBe(true);

    await vi.advanceTimersByTimeAsync(100);
    expect(server.streams[2]!.body).toEqual({ v: 2, covered: [], fresh: ["a", "b"] });
  });

  it("closes the stream after the release delay once nothing is watched", async () => {
    const server = fakeServer();
    start(server, { releaseDelayMs: 1_000 });
    const release = live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);

    release();
    release();
    await vi.advanceTimersByTimeAsync(999);
    expect(server.streams[0]!.signal.aborted).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect(server.streams[0]!.signal.aborted).toBe(true);
    expect(live.state).toBe("idle");
  });

  it("reference-counts the same token", async () => {
    const server = fakeServer();
    start(server, { releaseDelayMs: 0 });
    const first = live.watch(token("a"));
    const second = live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(0);

    first();
    await vi.advanceTimersByTimeAsync(10);
    expect(server.streams).toHaveLength(1);
    expect(server.streams[0]!.signal.aborted).toBe(false);
    second();
    await vi.advanceTimersByTimeAsync(0);
    expect(live.state).toBe("idle");
  });

  it("treats a silent stream as dead", async () => {
    const server = fakeServer();
    start(server, { heartbeatTimeoutMs: 1_000 });
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(READY);
    await vi.advanceTimersByTimeAsync(900);
    server.streams[0]!.send(":heartbeat\n\n");
    await vi.advanceTimersByTimeAsync(900);
    expect(live.state).toBe("live");

    await vi.advanceTimersByTimeAsync(100);
    expect(live.state).toBe("reconnecting");
    expect(String(errors[0])).toContain("heartbeat");
  });

  it("reports rejected tokens, HTTP failures and unsupported versions", async () => {
    const failing = fakeServer(503);
    start(failing);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    expect(String(errors[0])).toContain("HTTP 503");
    expect(live.state).toBe("reconnecting");
    live.close();

    const server = fakeServer();
    start(server);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send('event: ready\ndata: {"v":2,"rejected":2}\n\n');
    await vi.advanceTimersByTimeAsync(0);
    expect(String(errors[0])).toContain("2 live token(s) were rejected");
    expect(live.state).toBe("live");
    live.close();

    const old = fakeServer();
    start(old);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    old.streams[0]!.send('event: ready\ndata: {"version":1}\n\n');
    await vi.advanceTimersByTimeAsync(0);
    expect(String(errors[0])).toContain("Unsupported live protocol version");
    expect(live.state).toBe("connecting");
  });

  it("ignores invalidations before ready and isolates listener failures", async () => {
    const server = fakeServer();
    start(server);
    live.onInvalidate(() => { throw new Error("listener"); });
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    server.streams[0]!.send(invalidate("a"));
    server.streams[0]!.send(READY);
    server.streams[0]!.send(invalidate("a"));
    await vi.advanceTimersByTimeAsync(0);

    expect(invalidated).toEqual([["a"]]);
    expect(errors.map(String)).toEqual(["Error: listener"]);
  });

  it("invalidate delivers local tags and drops invalid ones", () => {
    start(fakeServer());
    live.invalidate(["list:42", "bad tag"]);
    live.invalidate(["bad tag"]);
    expect(invalidated).toEqual([["list:42"]]);
  });

  it("close aborts everything and refuses new watches", async () => {
    const server = fakeServer();
    start(server);
    live.watch(token("a"));
    await vi.advanceTimersByTimeAsync(50);
    live.close();
    expect(server.streams[0]!.signal.aborted).toBe(true);
    expect(live.state).toBe("closed");
    expect(() => live.watch(token("b"))).toThrow("closed");
    await vi.advanceTimersByTimeAsync(1_000);
    expect(server.streams).toHaveLength(1);
    expect(errors).toEqual([]);
  });
});
