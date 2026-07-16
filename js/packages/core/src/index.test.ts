import { readFileSync } from "node:fs";
import { describe, expect, it, vi } from "vitest";
import { SseQueryBridgeClient, type EventSourceLike } from "./index.js";

class FakeSource implements EventSourceLike {
  readonly listeners = new Map<string, (event: Event) => void>();
  close = vi.fn();
  addEventListener(type: string, listener: (event: Event) => void): void { this.listeners.set(type, listener); }
  emit(type: string, data = "", lastEventId = ""): void {
    this.listeners.get(type)?.(new MessageEvent(type, { data, lastEventId }));
  }
}

const fixture = JSON.parse(readFileSync(new URL("../../../../protocol/fixtures/v1.json", import.meta.url), "utf8")) as {
  valid: Array<{ name: string; targets: string[]; event: string; lastEventId?: string; data: unknown }>;
  invalid: Array<{ name: string; targets: string[]; event: string; lastEventId?: string; data: unknown }>;
  unsupported: Array<{ name: string; targets: string[]; event: string; lastEventId?: string; data: unknown }>;
};
const TARGETS = new Set(["java-event", "browser-client"]);

describe("SseQueryBridgeClient", () => {
  it("declares recognized targets for every conformance case", () => {
    for (const item of [...fixture.valid, ...fixture.invalid, ...fixture.unsupported]) {
      expect(item.targets, item.name).not.toHaveLength(0);
      expect(item.targets.every((target) => TARGETS.has(target)), item.name).toBe(true);
    }
  });

  it("reference counts topics and debounces connection changes", async () => {
    const urls: string[] = [];
    const sources: FakeSource[] = [];
    const client = new SseQueryBridgeClient({ eventSourceFactory: (url) => {
      urls.push(url); const source = new FakeSource(); sources.push(source); return source;
    } });
    const first = client.registerTopics(["orders", "customers"]);
    const second = client.registerTopics(["orders"]);
    expect(urls).toHaveLength(0);
    await vi.waitFor(() => expect(urls).toEqual(["/sse-query-bridge/events?topics=customers%2Corders"]));
    first.dispose();
    await vi.waitFor(() => expect(urls.at(-1)).toBe("/sse-query-bridge/events?topics=orders"));
    second.dispose();
    await vi.waitFor(() => expect(sources.at(-1)?.close).toHaveBeenCalled());
  });

  it("consumes canonical fixtures and never delivers invalid events", async () => {
    let source!: FakeSource;
    const errors = vi.fn();
    const events = vi.fn();
    const resync = vi.fn();
    const client = new SseQueryBridgeClient({ onError: errors, eventSourceFactory: () => (source = new FakeSource()) });
    client.subscribeEvents(events);
    client.subscribeResync(resync);
    client.registerTopics(["tenant:acme/orders"]);
    await vi.waitFor(() => expect(source).toBeDefined());
    for (const item of fixture.valid.filter(targetsBrowser)) source.emit(item.event, JSON.stringify(item.data), item.lastEventId);
    expect(resync).toHaveBeenCalledWith(["tenant:acme/orders"]);
    expect(events).toHaveBeenCalledWith(fixture.valid[1]?.data);
    const rejected = [...fixture.invalid, ...fixture.unsupported].filter(targetsBrowser);
    for (const item of rejected) source.emit(item.event, JSON.stringify(item.data), item.lastEventId);
    expect(events).toHaveBeenCalledOnce();
    expect(errors).toHaveBeenCalledTimes(rejected.length);
  });

  it("emits one resync per ready, including after forced reconnect", async () => {
    const sources: FakeSource[] = [];
    const client = new SseQueryBridgeClient({ eventSourceFactory: () => { const source = new FakeSource(); sources.push(source); return source; } });
    const resync = vi.fn();
    client.subscribeResync(resync);
    const first = client.registerTopics(["orders"]);
    await vi.waitFor(() => expect(sources).toHaveLength(1));
    sources[0]?.emit("ready", '{"version":1}');
    client.registerTopics(["customers"]);
    await vi.waitFor(() => expect(sources).toHaveLength(2));
    sources[1]?.emit("ready", '{"version":1}');
    expect(resync).toHaveBeenNthCalledWith(1, ["orders"]);
    expect(resync).toHaveBeenNthCalledWith(2, ["customers", "orders"]);
    first.dispose();
  });

  it("reports connection state and errors separately from event listeners", async () => {
    let source!: FakeSource;
    const states: string[] = [];
    const errors = vi.fn();
    const events = vi.fn();
    const client = new SseQueryBridgeClient({ onError: errors, eventSourceFactory: () => (source = new FakeSource()) });
    client.subscribeState((state) => states.push(state));
    client.subscribeEvents(events);
    client.registerTopics(["orders"]);
    await vi.waitFor(() => expect(source).toBeDefined());
    source.emit("open");
    source.emit("error");
    expect(states).toEqual(["connecting", "open", "degraded"]);
    expect(errors).toHaveBeenCalledOnce();
    expect(events).not.toHaveBeenCalled();
  });

  it("isolates event, resync, and state listener failures", async () => {
    let source!: FakeSource;
    const errors = vi.fn();
    const eventFailure = new Error("event listener failed");
    const resyncFailure = new Error("resync listener failed");
    const stateFailure = new Error("state listener failed");
    const event = vi.fn();
    const resync = vi.fn();
    const state = vi.fn();
    const client = new SseQueryBridgeClient({ onError: errors, eventSourceFactory: () => (source = new FakeSource()) });
    client.subscribeEvents(() => { throw eventFailure; });
    client.subscribeEvents(event);
    client.subscribeResync(() => { throw resyncFailure; });
    client.subscribeResync(resync);
    client.registerTopics(["orders"]);
    await vi.waitFor(() => expect(source).toBeDefined());

    source.emit("ready", '{"version":1}');
    source.emit("invalidate", '{"version":1,"id":"1","topic":"orders","occurredAt":"2026-01-01T00:00:00Z"}', "1");
    client.subscribeState(() => { throw stateFailure; });
    client.subscribeState(state);
    expect(() => source.emit("open")).not.toThrow();

    expect(resync).toHaveBeenCalledWith(["orders"]);
    expect(event).toHaveBeenCalledWith({ version: 1, id: "1", topic: "orders", occurredAt: "2026-01-01T00:00:00Z" });
    expect(state).toHaveBeenCalledWith("open");
    expect(errors.mock.calls).toEqual([[resyncFailure], [eventFailure], [stateFailure]]);
  });

  it("closes idempotently and stale registrations cannot reopen it", async () => {
    const sources: FakeSource[] = [];
    const client = new SseQueryBridgeClient({ eventSourceFactory: () => { const source = new FakeSource(); sources.push(source); return source; } });
    const registration = client.registerTopics(["orders"]);
    await vi.waitFor(() => expect(sources).toHaveLength(1));
    client.close();
    client.close();
    registration.dispose();
    await new Promise((resolve) => setTimeout(resolve, 1));
    expect(sources).toHaveLength(1);
    expect(sources[0]?.close).toHaveBeenCalledOnce();
    expect(() => client.registerTopics(["orders"])).toThrow("closed");
  });
});

function targetsBrowser(item: { targets: string[] }): boolean {
  return item.targets.includes("browser-client");
}
