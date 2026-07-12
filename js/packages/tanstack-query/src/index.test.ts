import type { QueryClient } from "@tanstack/query-core";
import type { SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { describe, expect, it, vi } from "vitest";
import { createTanStackBridge } from "./index.js";

describe("createTanStackBridge", () => {
  it("reference-counts mappings and invalidates exact active keys", () => {
    const harness = clientHarness();
    const invalidateQueries = vi.fn(() => Promise.resolve());
    const bridge = createTanStackBridge(harness.client, { invalidateQueries } as unknown as QueryClient);
    const first = bridge.register({ topic: "orders", queryKey: ["orders", { status: "open" }] });
    const second = bridge.register({ topic: "orders", queryKey: ["orders", { status: "open" }] });
    const customers = bridge.register({ topic: "customers", queryKey: ["customers"] });

    expect(harness.registerTopics).toHaveBeenCalledTimes(2);
    harness.event({ version: 1, id: "1", topic: "orders", occurredAt: "2026-01-01T00:00:00Z" });
    expect(invalidateQueries).toHaveBeenCalledOnce();
    expect(invalidateQueries).toHaveBeenLastCalledWith({ queryKey: ["orders", { status: "open" }], exact: true });

    first.dispose();
    harness.event({ version: 1, id: "2", topic: "orders", occurredAt: "2026-01-01T00:00:01Z" });
    expect(invalidateQueries).toHaveBeenCalledTimes(2);
    second.dispose();
    expect(harness.topicDisposals[0]).toHaveBeenCalledOnce();
    harness.event({ version: 1, id: "3", topic: "orders", occurredAt: "2026-01-01T00:00:02Z" });
    expect(invalidateQueries).toHaveBeenCalledTimes(2);
    customers.dispose();
  });

  it("invalidates each active mapping once on resync and disposes cleanly", () => {
    const harness = clientHarness();
    const invalidateQueries = vi.fn(() => Promise.resolve());
    const bridge = createTanStackBridge(harness.client, { invalidateQueries } as unknown as QueryClient);
    bridge.register({ topic: "orders", queryKey: ["orders"] });
    bridge.register({ topic: "orders", queryKey: ["orders", 42] });
    bridge.register({ topic: "orders", queryKey: ["orders"] });

    harness.resync(["orders"]);
    expect(invalidateQueries).toHaveBeenCalledTimes(2);
    expect(invalidateQueries).toHaveBeenNthCalledWith(1, { queryKey: ["orders"], exact: true });
    expect(invalidateQueries).toHaveBeenNthCalledWith(2, { queryKey: ["orders", 42], exact: true });

    bridge.dispose();
    bridge.dispose();
    expect(harness.unsubscribeEvents).toHaveBeenCalledOnce();
    expect(harness.unsubscribeResync).toHaveBeenCalledOnce();
    expect(harness.topicDisposals[0]).toHaveBeenCalledOnce();
    expect(() => bridge.register({ topic: "orders", queryKey: ["orders"] })).toThrow("disposed");
  });
});

function clientHarness() {
  type Event = { readonly version: 1; readonly id: string; readonly topic: string; readonly occurredAt: string };
  let event!: (value: Event) => void;
  let resync!: (topics: readonly string[]) => void;
  const topicDisposals: ReturnType<typeof vi.fn>[] = [];
  const unsubscribeEvents = vi.fn();
  const unsubscribeResync = vi.fn();
  const registerTopics = vi.fn(() => {
    const dispose = vi.fn();
    topicDisposals.push(dispose);
    return { dispose };
  });
  const client = {
    subscribeEvents: vi.fn((listener: (value: Event) => void) => { event = listener; return unsubscribeEvents; }),
    subscribeResync: vi.fn((listener: (topics: readonly string[]) => void) => { resync = listener; return unsubscribeResync; }),
    registerTopics,
  } as unknown as SseQueryBridgeClient;
  return {
    client,
    event: (value: Event) => event(value),
    resync: (topics: readonly string[]) => resync(topics),
    registerTopics,
    topicDisposals,
    unsubscribeEvents,
    unsubscribeResync,
  };
}
