import type { SseQueryBridgeClient, TopicRegistration } from "@khopland/sse-query-bridge";
import { act, create } from "react-test-renderer";
import { describe, expect, it, vi } from "vitest";
import { useSseQueryBridgeTopics } from "./index.js";

(globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

describe("useSseQueryBridgeTopics", () => {
  it("registers normalized topics and disposes on change and unmount", () => {
    const registrations: TopicRegistration[] = [];
    const registerTopics = vi.fn(() => {
      const registration = { dispose: vi.fn() };
      registrations.push(registration);
      return registration;
    });
    const client = { registerTopics } as unknown as SseQueryBridgeClient;

    function Subject({ topics }: { topics: readonly string[] }) {
      useSseQueryBridgeTopics(client, topics);
      return null;
    }

    let renderer!: ReturnType<typeof create>;
    act(() => { renderer = create(<Subject topics={["orders", "customers", "orders"]} />); });
    expect(registerTopics).toHaveBeenCalledWith(["customers", "orders"]);

    act(() => { renderer.update(<Subject topics={["customers"]} />); });
    expect(registrations[0]?.dispose).toHaveBeenCalledOnce();
    expect(registerTopics).toHaveBeenLastCalledWith(["customers"]);

    act(() => { renderer.unmount(); });
    expect(registrations[1]?.dispose).toHaveBeenCalledOnce();
  });
});
