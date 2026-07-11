import type { QueryClient } from "@tanstack/query-core";
import type { BridgeEvent, BridgeEventListener, SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { describe, expect, it, vi } from "vitest";
import { createTanStackBridge } from "./index.js";

describe("createTanStackBridge", () => {
  it("invalidates every raw query key supplied by an event", () => {
    let listener!: BridgeEventListener;
    const unsubscribe = vi.fn();
    const topicRegistration = { dispose: vi.fn() };
    const globalRegistration = { dispose: vi.fn() };
    const client = {
      subscribe: vi.fn((next: BridgeEventListener) => { listener = next; return unsubscribe; }),
      registerTopics: vi.fn(() => topicRegistration),
      registerAll: vi.fn(() => globalRegistration),
    } as unknown as SseQueryBridgeClient;
    const invalidateQueries = vi.fn(() => Promise.resolve());
    const queryClient = { invalidateQueries } as unknown as QueryClient;
    const bridge = createTanStackBridge(client, queryClient);

    const registration = bridge.registerTopics(["orders"]);
    listener(event({ queryKeys: [["orders"], ["orders", 42]] }));

    expect(client.registerTopics).toHaveBeenCalledWith(["orders"]);
    expect(invalidateQueries).toHaveBeenNthCalledWith(1, { queryKey: ["orders"] });
    expect(invalidateQueries).toHaveBeenNthCalledWith(2, { queryKey: ["orders", 42] });

    registration.dispose();
    expect(topicRegistration.dispose).toHaveBeenCalledOnce();
    const all = bridge.registerAll();
    expect(client.registerAll).toHaveBeenCalledOnce();
    all.dispose();
    expect(globalRegistration.dispose).toHaveBeenCalledOnce();
    bridge.dispose();
    expect(unsubscribe).toHaveBeenCalledOnce();
  });
});

function event(overrides: Partial<BridgeEvent> = {}): BridgeEvent {
  return {
    id: "event-1",
    topic: "orders",
    queryKeys: [],
    occurredAt: "2026-01-01T00:00:00Z",
    ...overrides,
  };
}
