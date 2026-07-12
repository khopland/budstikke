import { hashKey, type QueryClient, type QueryKey } from "@tanstack/query-core";
import type { SseQueryBridgeClient, TopicRegistration } from "@khopland/sse-query-bridge";

export interface QueryMapping {
  readonly topic: string;
  readonly queryKey: QueryKey;
}

export interface MappingRegistration {
  dispose(): void;
}

export interface TanStackBridge {
  register(mapping: QueryMapping): MappingRegistration;
  dispose(): void;
}

interface ActiveMapping {
  readonly queryKey: QueryKey;
  references: number;
}

interface TopicMappings {
  readonly registration: TopicRegistration;
  readonly mappings: Map<string, ActiveMapping>;
}

/** Connects exact SSE topics to frontend-owned TanStack Query keys. */
export function createTanStackBridge(
  client: SseQueryBridgeClient,
  queryClient: QueryClient,
): TanStackBridge {
  const topics = new Map<string, TopicMappings>();
  let disposed = false;

  const invalidate = (queryKey: QueryKey) => {
    void queryClient.invalidateQueries({ queryKey, exact: true });
  };
  const unsubscribeEvents = client.subscribeEvents(({ topic }) => {
    for (const mapping of topics.get(topic)?.mappings.values() ?? []) invalidate(mapping.queryKey);
  });
  const unsubscribeResync = client.subscribeResync(() => {
    for (const topic of topics.values()) {
      for (const mapping of topic.mappings.values()) invalidate(mapping.queryKey);
    }
  });

  return {
    register({ topic, queryKey }) {
      if (disposed) throw new Error("TanStack bridge is disposed");
      let topicMappings = topics.get(topic);
      if (!topicMappings) {
        topicMappings = { registration: client.registerTopics([topic]), mappings: new Map() };
        topics.set(topic, topicMappings);
      }

      const key = hashKey(queryKey);
      const existing = topicMappings.mappings.get(key);
      if (existing) existing.references++;
      else topicMappings.mappings.set(key, { queryKey, references: 1 });

      let active = true;
      return { dispose() {
        if (!active) return;
        active = false;
        const currentTopic = topics.get(topic);
        const current = currentTopic?.mappings.get(key);
        if (!currentTopic || !current) return;
        if (--current.references === 0) currentTopic.mappings.delete(key);
        if (!currentTopic.mappings.size) {
          currentTopic.registration.dispose();
          topics.delete(topic);
        }
      } };
    },
    dispose() {
      if (disposed) return;
      disposed = true;
      unsubscribeEvents();
      unsubscribeResync();
      for (const topic of topics.values()) topic.registration.dispose();
      topics.clear();
    },
  };
}
