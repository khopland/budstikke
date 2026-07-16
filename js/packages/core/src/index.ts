export interface BridgeEvent {
  readonly version: 1;
  readonly id: string;
  readonly topic: string;
  readonly occurredAt: string;
}

export type ConnectionState = "connecting" | "open" | "degraded" | "closed";
export type BridgeEventListener = (event: BridgeEvent) => void;
export type ResyncListener = (topics: readonly string[]) => void;

export interface EventSourceLike {
  close(): void;
  addEventListener(type: string, listener: (event: Event) => void): void;
}

export interface BridgeClientOptions {
  url?: string;
  topicsParameter?: string;
  eventSourceFactory?: (url: string) => EventSourceLike;
  /** Reports transport, protocol-validation, and isolated application-listener failures. */
  onError?: (error: unknown) => void;
}

export interface TopicRegistration {
  dispose(): void;
}

const TOPIC = /^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/;
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z$/;

export class SseQueryBridgeClient {
  readonly #options: Required<Pick<BridgeClientOptions, "url" | "topicsParameter">> & BridgeClientOptions;
  readonly #topicReferences = new Map<string, number>();
  readonly #eventListeners = new Set<BridgeEventListener>();
  readonly #resyncListeners = new Set<ResyncListener>();
  readonly #stateListeners = new Set<(state: ConnectionState) => void>();
  #source?: EventSourceLike;
  #reconnectTimer?: ReturnType<typeof setTimeout>;
  #generation = 0;
  #closed = false;
  #state: ConnectionState = "closed";

  constructor(options: BridgeClientOptions = {}) {
    this.#options = { url: "/sse-query-bridge/events", topicsParameter: "topics", ...options };
  }

  get topics(): readonly string[] {
    return [...this.#topicReferences.keys()].sort();
  }

  get state(): ConnectionState {
    return this.#state;
  }

  registerTopics(topics: Iterable<string>): TopicRegistration {
    if (this.#closed) throw new Error("SSE Query Bridge client is closed");
    const generation = this.#generation;
    const registered = [...new Set(topics)].map(validateTopic);
    for (const topic of registered) this.#topicReferences.set(topic, (this.#topicReferences.get(topic) ?? 0) + 1);
    if (registered.length) this.#scheduleReconnect();

    let active = true;
    return { dispose: () => {
      if (!active) return;
      active = false;
      if (generation !== this.#generation) return;
      for (const topic of registered) {
        const count = this.#topicReferences.get(topic);
        if (count === 1) this.#topicReferences.delete(topic);
        else if (count) this.#topicReferences.set(topic, count - 1);
      }
      if (registered.length) this.#scheduleReconnect();
    } };
  }

  /** Listener failures are reported through `onError` and isolated. */
  subscribeEvents(listener: BridgeEventListener): () => void {
    this.#eventListeners.add(listener);
    return () => this.#eventListeners.delete(listener);
  }

  /** Listener failures are reported through `onError` and isolated. */
  subscribeResync(listener: ResyncListener): () => void {
    this.#resyncListeners.add(listener);
    return () => this.#resyncListeners.delete(listener);
  }

  /** Listener failures are reported through `onError` and isolated. */
  subscribeState(listener: (state: ConnectionState) => void): () => void {
    this.#stateListeners.add(listener);
    return () => this.#stateListeners.delete(listener);
  }

  close(): void {
    if (this.#closed) return;
    this.#closed = true;
    this.#generation++;
    if (this.#reconnectTimer) clearTimeout(this.#reconnectTimer);
    this.#source?.close();
    this.#source = undefined;
    this.#topicReferences.clear();
    this.#setState("closed");
  }

  #scheduleReconnect(): void {
    if (this.#reconnectTimer) clearTimeout(this.#reconnectTimer);
    this.#reconnectTimer = setTimeout(() => {
      this.#reconnectTimer = undefined;
      this.#reconnect();
    }, 0);
  }

  #reconnect(): void {
    this.#source?.close();
    this.#source = undefined;
    if (!this.#topicReferences.size || this.#closed) {
      this.#setState("closed");
      return;
    }
    this.#setState("connecting");
    const url = new URL(this.#options.url, globalThis.location?.href ?? "http://localhost");
    url.searchParams.set(this.#options.topicsParameter, this.topics.join(","));
    const source = this.#options.eventSourceFactory
      ? this.#options.eventSourceFactory(relativeIfConfigured(this.#options.url, url))
      : new EventSource(relativeIfConfigured(this.#options.url, url));
    source.addEventListener("open", () => this.#setState("open"));
    source.addEventListener("ready", (event) => this.#handleReady(event as MessageEvent<string>));
    source.addEventListener("invalidate", (event) => this.#handleInvalidate(event as MessageEvent<string>));
    source.addEventListener("error", (error) => {
      this.#setState("degraded");
      this.#options.onError?.(error);
    });
    this.#source = source;
  }

  #handleReady(message: MessageEvent<string>): void {
    try {
      const value = JSON.parse(message.data) as unknown;
      if (!isRecord(value) || value.version !== 1) throw new TypeError("Invalid ready event");
      this.#notify(this.#resyncListeners, this.topics);
    } catch (error) {
      this.#options.onError?.(error);
    }
  }

  #handleInvalidate(message: MessageEvent<string>): void {
    try {
      const value = JSON.parse(message.data) as unknown;
      if (!isBridgeEvent(value) || message.lastEventId !== value.id) throw new TypeError("Invalid invalidate event");
      this.#notify(this.#eventListeners, value);
    } catch (error) {
      this.#options.onError?.(error);
    }
  }

  #setState(state: ConnectionState): void {
    if (state === this.#state) return;
    this.#state = state;
    this.#notify(this.#stateListeners, state);
  }

  #notify<T>(listeners: Set<(value: T) => void>, value: T): void {
    for (const listener of listeners) {
      try {
        listener(value);
      } catch (error) {
        this.#options.onError?.(error);
      }
    }
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function isBridgeEvent(value: unknown): value is BridgeEvent {
  if (!isRecord(value)) return false;
  return value.version === 1 && typeof value.id === "string" && isValidId(value.id)
    && typeof value.topic === "string" && TOPIC.test(value.topic)
    && typeof value.occurredAt === "string" && isValidInstant(value.occurredAt);
}

function isValidId(id: string): boolean {
  return id.length <= 128 && id.trim().length > 0 && !/[\r\n\0]/.test(id);
}

function isValidInstant(value: string): boolean {
  const match = INSTANT.exec(value);
  if (!match) return false;
  const date = new Date(value);
  return !Number.isNaN(date.getTime())
    && date.getUTCFullYear() === Number(value.slice(0, 4))
    && date.getUTCMonth() + 1 === Number(value.slice(5, 7))
    && date.getUTCDate() === Number(value.slice(8, 10))
    && date.getUTCHours() === Number(value.slice(11, 13))
    && date.getUTCMinutes() === Number(value.slice(14, 16))
    && date.getUTCSeconds() === Number(value.slice(17, 19));
}

function validateTopic(topic: string): string {
  if (!TOPIC.test(topic)) throw new TypeError(`Invalid topic: ${topic}`);
  return topic;
}

function relativeIfConfigured(configured: string, url: URL): string {
  return configured.startsWith("/") ? `${url.pathname}${url.search}${url.hash}` : url.toString();
}
