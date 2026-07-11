export type BridgeQueryKey = readonly unknown[];

/** Wire envelope emitted by the Spring starter. */
export interface BridgeEvent {
  id: string;
  /** The single exact topic affected by this event. */
  topic: string;
  queryKeys: readonly BridgeQueryKey[];
  occurredAt: string;
}

export type BridgeEventListener = (event: BridgeEvent) => void;

export interface EventSourceLike {
  close(): void;
  addEventListener(type: string, listener: (event: MessageEvent<string>) => void): void;
}

export interface BridgeClientOptions {
  /** SSE endpoint. Relative URLs remain same-origin. */
  url?: string;
  /** Query parameter used for the comma-separated exact topic list. */
  topicsParameter?: string;
  /** Named SSE event emitted by the server. */
  eventName?: string;
  eventSourceFactory?: (url: string) => EventSourceLike;
  onError?: (error: unknown) => void;
}

export interface TopicRegistration {
  dispose(): void;
}

/**
 * Owns one EventSource and reconnects it when the set of registered topics changes.
 * Topic registrations are reference counted so independently mounted pages/components
 * can safely share one client.
 */
export class SseQueryBridgeClient {
  readonly #options: Required<Pick<BridgeClientOptions, "url" | "topicsParameter" | "eventName">> & BridgeClientOptions;
  readonly #topicReferences = new Map<string, number>();
  readonly #listeners = new Set<BridgeEventListener>();
  #source?: EventSourceLike;
  #globalReferences = 0;
  #registrationGeneration = 0;

  constructor(options: BridgeClientOptions = {}) {
    this.#options = {
      url: "/sse-query-bridge/events",
      topicsParameter: "topics",
      eventName: "invalidate",
      ...options,
    };
  }

  get topics(): readonly string[] {
    return [...this.#topicReferences.keys()].sort();
  }

  registerTopics(topics: Iterable<string>): TopicRegistration {
    const generation = this.#registrationGeneration;
    const registered = [...new Set(topics)].map(validateTopic);
    for (const topic of registered) {
      this.#topicReferences.set(topic, (this.#topicReferences.get(topic) ?? 0) + 1);
    }
    if (registered.length > 0) this.#reconnect();

    let active = true;
    return {
      dispose: () => {
        if (!active) return;
        active = false;
        if (generation !== this.#registrationGeneration) return;
        for (const topic of registered) {
          const references = this.#topicReferences.get(topic);
          if (references === 1) this.#topicReferences.delete(topic);
          else if (references !== undefined) this.#topicReferences.set(topic, references - 1);
        }
        if (registered.length > 0) this.#reconnect();
      },
    };
  }

  /** Registers an unfiltered/global stream connection. Reference counted like topics. */
  registerAll(): TopicRegistration {
    const generation = this.#registrationGeneration;
    this.#globalReferences += 1;
    this.#reconnect();
    let active = true;
    return {
      dispose: () => {
        if (!active) return;
        active = false;
        if (generation !== this.#registrationGeneration) return;
        this.#globalReferences -= 1;
        this.#reconnect();
      },
    };
  }

  subscribe(listener: BridgeEventListener): () => void {
    this.#listeners.add(listener);
    return () => this.#listeners.delete(listener);
  }

  close(): void {
    this.#source?.close();
    this.#source = undefined;
    this.#topicReferences.clear();
    this.#globalReferences = 0;
    this.#registrationGeneration += 1;
  }

  #reconnect(): void {
    this.#source?.close();
    this.#source = undefined;
    if (this.#topicReferences.size === 0 && this.#globalReferences === 0) return;

    const url = new URL(this.#options.url, globalThis.location?.href ?? "http://localhost");
    if (this.#globalReferences === 0) {
      url.searchParams.set(this.#options.topicsParameter, this.topics.join(","));
    } else {
      url.searchParams.delete(this.#options.topicsParameter);
    }
    const source = this.#options.eventSourceFactory
      ? this.#options.eventSourceFactory(relativeIfConfigured(this.#options.url, url))
      : new EventSource(relativeIfConfigured(this.#options.url, url));
    source.addEventListener(this.#options.eventName, (message) => this.#handleMessage(message));
    source.addEventListener("error", (error) => this.#options.onError?.(error));
    this.#source = source;
  }

  #handleMessage(message: MessageEvent<string>): void {
    try {
      const parsed = JSON.parse(message.data) as BridgeEvent;
      if (
        !parsed ||
        typeof parsed.topic !== "string" ||
        !Array.isArray(parsed.queryKeys) ||
        !parsed.queryKeys.every(Array.isArray)
      ) {
        throw new TypeError("Invalid SSE Query Bridge event");
      }
      const event = message.lastEventId && !parsed.id ? { ...parsed, id: message.lastEventId } : parsed;
      for (const listener of this.#listeners) listener(event);
    } catch (error) {
      this.#options.onError?.(error);
    }
  }
}

function validateTopic(topic: string): string {
  const normalized = topic.trim();
  if (!normalized || normalized.includes(",")) {
    throw new TypeError("Topics must be non-empty and cannot contain commas");
  }
  return normalized;
}

function relativeIfConfigured(configured: string, url: URL): string {
  return configured.startsWith("/") ? `${url.pathname}${url.search}${url.hash}` : url.toString();
}
