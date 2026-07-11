import type { SseQueryBridgeClient } from "@khopland/sse-query-bridge";
import { useEffect, useMemo } from "react";

/**
 * Keeps exact topics registered for the lifetime of the component.
 * Pass a stable array when convenient; topic values, rather than array identity,
 * determine when the registration changes.
 */
export function useSseQueryBridgeTopics(
  client: SseQueryBridgeClient,
  topics: readonly string[],
): void {
  const topicKey = useMemo(() => [...new Set(topics)].sort().join("\u0000"), [topics]);
  useEffect(() => {
    if (!topicKey) return;
    const registration = client.registerTopics(topicKey.split("\u0000"));
    return () => registration.dispose();
  }, [client, topicKey]);
}
