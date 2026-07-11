import { describe, expect, it, vi } from "vitest";
import { SseQueryBridgeClient, type EventSourceLike } from "./index.js";

class FakeSource implements EventSourceLike {
  readonly listeners = new Map<string, (event: MessageEvent<string>) => void>();
  close = vi.fn();
  addEventListener(type: string, listener: (event: MessageEvent<string>) => void): void {
    this.listeners.set(type, listener);
  }
}

describe("SseQueryBridgeClient", () => {
  it("reference counts exact topics and reconnects with a stable URL", () => {
    const urls: string[] = [];
    const sources: FakeSource[] = [];
    const client = new SseQueryBridgeClient({ eventSourceFactory: (url) => {
      urls.push(url); const source = new FakeSource(); sources.push(source); return source;
    }});
    const first = client.registerTopics(["orders", "customers"]);
    const second = client.registerTopics(["orders"]);
    first.dispose();
    expect(client.topics).toEqual(["orders"]);
    expect(urls.at(-1)).toBe("/sse-query-bridge/events?topics=orders");
    second.dispose();
    expect(client.topics).toEqual([]);
    expect(sources.at(-1)?.close).toHaveBeenCalled();
  });

  it("delivers valid JSON events", () => {
    let source!: FakeSource;
    const client = new SseQueryBridgeClient({ eventSourceFactory: () => (source = new FakeSource()) });
    const listener = vi.fn();
    client.subscribe(listener);
    client.registerTopics(["orders"]);
    source.listeners.get("invalidate")?.(new MessageEvent("invalidate", {
      data: JSON.stringify({ topic: "orders", queryKeys: [["orders", 42]], occurredAt: "2026-01-01T00:00:00Z" }),
      lastEventId: "42",
    }));
    expect(listener).toHaveBeenCalledWith({
      topic: "orders",
      queryKeys: [["orders", 42]],
      occurredAt: "2026-01-01T00:00:00Z",
      id: "42",
    });
  });

  it("opens an unfiltered connection while any global registration is active", () => {
    const urls: string[] = [];
    const client = new SseQueryBridgeClient({ eventSourceFactory: (url) => {
      urls.push(url); return new FakeSource();
    }});
    const topic = client.registerTopics(["orders"]);
    const firstGlobal = client.registerAll();
    const secondGlobal = client.registerAll();
    expect(urls.at(-1)).toBe("/sse-query-bridge/events");

    firstGlobal.dispose();
    expect(urls.at(-1)).toBe("/sse-query-bridge/events");
    secondGlobal.dispose();
    expect(urls.at(-1)).toBe("/sse-query-bridge/events?topics=orders");
    topic.dispose();
  });

  it("does not reconnect when a global registration is disposed after close", () => {
    const sources: FakeSource[] = [];
    const client = new SseQueryBridgeClient({ eventSourceFactory: () => {
      const source = new FakeSource(); sources.push(source); return source;
    }});
    const registration = client.registerAll();

    client.close();
    registration.dispose();

    expect(sources).toHaveLength(1);
    expect(sources[0]?.close).toHaveBeenCalledOnce();
  });

  it("supports a configurable named SSE event", () => {
    let source!: FakeSource;
    const client = new SseQueryBridgeClient({
      eventName: "custom-invalidation",
      eventSourceFactory: () => (source = new FakeSource()),
    });
    client.registerAll();
    expect(source.listeners.has("custom-invalidation")).toBe(true);
    expect(source.listeners.has("message")).toBe(false);
  });
});
