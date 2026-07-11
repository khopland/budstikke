import type { QueryClient, QueryKey } from "@tanstack/query-core";
import type { SseQueryBridgeClient, TopicRegistration } from "@khopland/sse-query-bridge";

export interface TanStackBridge {
  registerTopics(topics: Iterable<string>): TopicRegistration;
  registerAll(): TopicRegistration;
  dispose(): void;
}

/** Connects exact SSE topics to TanStack Query invalidations. */
export function createTanStackBridge(
  client: SseQueryBridgeClient,
  queryClient: QueryClient,
): TanStackBridge {
  const unsubscribe = client.subscribe((event) => {
    for (const queryKey of event.queryKeys) {
      void queryClient.invalidateQueries({ queryKey: queryKey as QueryKey });
    }
  });

  return {
    registerTopics(topics) {
      return client.registerTopics(topics);
    },
    registerAll() {
      return client.registerAll();
    },
    dispose() {
      unsubscribe();
    },
  };
}
