/** The tags a query response read, with the server's signed proof. From `Live-Tags` and `Live-Token`. */
export interface LiveToken {
  readonly tags: readonly string[];
  readonly token: string;
}

/**
 * - `idle`: nothing to watch, no stream open
 * - `connecting`: opening the first stream
 * - `live`: a stream is ready and delivering invalidations
 * - `reconnecting`: a stream was lost; retrying with backoff
 * - `closed`: {@link Live.close} was called
 */
export type LiveState = "idle" | "connecting" | "live" | "reconnecting" | "closed";

export type InvalidateListener = (tags: readonly string[]) => void;
export type StateListener = (state: LiveState) => void;

export interface LiveOptions {
  /** The stream endpoint. Default `/sse-query-bridge/live`. */
  url?: string;
  /** The fetch implementation. Default `globalThis.fetch`. */
  fetch?: typeof fetch;
  /** Extra headers for the subscribe request, such as a CSRF token. Called for every request. */
  headers?: () => Record<string, string>;
  /** How long to gather new tokens before opening a stream. Default 50 ms. */
  debounceMs?: number;
  /** How long to wait before dropping released tokens from the stream. Default 2000 ms. */
  releaseDelayMs?: number;
  /** A stream that sends nothing for this long is treated as dead. Default 45000 ms (three heartbeats). */
  heartbeatTimeoutMs?: number;
  /** Reconnect backoff bounds. Default 500 ms to 15000 ms, with jitter. */
  reconnectDelayMs?: { readonly min: number; readonly max: number };
  /** Reports stream failures, rejected tokens and isolated listener failures. */
  onError?: (error: unknown) => void;
}

/** The browser side of protocol v2: one stream per page that follows the tokens being watched. */
export interface Live {
  readonly state: LiveState;
  /**
   * Subscribes to a token's tags until the returned function is called. Watching the same token
   * twice is reference-counted.
   */
  watch(token: LiveToken): () => void;
  /** Called with tags that may be stale, from the stream or from {@link Live.invalidate}. */
  onInvalidate(listener: InvalidateListener): () => void;
  onStateChange(listener: StateListener): () => void;
  /** Delivers tags to invalidate listeners as if they came from the stream, e.g. from `Live-Invalidated`. */
  invalidate(tags: readonly string[]): void;
  /** Closes the stream for good. */
  close(): void;
}

export const TAGS_HEADER = "Live-Tags";
export const TOKEN_HEADER = "Live-Token";
export const INVALIDATED_HEADER = "Live-Invalidated";

import { SseParser } from "./sse.js";

const TAG = /^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/;

/** Reads the `Live-Tags` and `Live-Token` headers; `undefined` when the response read nothing live. */
export function readLiveToken(source: Response | Headers): LiveToken | undefined {
  const headers = source instanceof Headers ? source : source.headers;
  const token = headers.get(TOKEN_HEADER)?.trim();
  const tags = splitTags(headers.get(TAGS_HEADER));
  return token && tags.length ? { tags, token } : undefined;
}

/** Reads the `Live-Invalidated` header; empty when the response invalidated nothing. */
export function readInvalidated(source: Response | Headers): string[] {
  return splitTags((source instanceof Headers ? source : source.headers).get(INVALIDATED_HEADER));
}

export function createLive(options: LiveOptions = {}): Live {
  return new LiveClient(options);
}

function splitTags(value: string | null): string[] {
  if (!value) return [];
  return [...new Set(value.split(/[\s,]+/).filter((tag) => TAG.test(tag)))];
}

interface Entry {
  refs: number;
  /** Covered by the active, ready stream: moving it to a new stream needs no catch-up. */
  covered: boolean;
}

interface Stream {
  readonly tokens: ReadonlySet<string>;
  readonly abort: AbortController;
  ready: boolean;
}

class LiveClient implements Live {
  readonly #url: string;
  readonly #fetch: typeof fetch;
  readonly #headers: () => Record<string, string>;
  readonly #debounceMs: number;
  readonly #releaseDelayMs: number;
  readonly #heartbeatTimeoutMs: number;
  readonly #reconnect: { readonly min: number; readonly max: number };
  readonly #onError: (error: unknown) => void;
  readonly #tokens = new Map<string, Entry>();
  readonly #invalidateListeners = new Set<InvalidateListener>();
  readonly #stateListeners = new Set<StateListener>();
  #active: Stream | undefined;
  #pending: Stream | undefined;
  #timer: ReturnType<typeof setTimeout> | undefined;
  #timerDue = Infinity;
  #attempt = 0;
  #state: LiveState = "idle";

  constructor(options: LiveOptions) {
    this.#url = options.url ?? "/sse-query-bridge/live";
    this.#fetch = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
    this.#headers = options.headers ?? (() => ({}));
    this.#debounceMs = options.debounceMs ?? 50;
    this.#releaseDelayMs = options.releaseDelayMs ?? 2_000;
    this.#heartbeatTimeoutMs = options.heartbeatTimeoutMs ?? 45_000;
    this.#reconnect = options.reconnectDelayMs ?? { min: 500, max: 15_000 };
    this.#onError = options.onError ?? (() => {});
  }

  get state(): LiveState {
    return this.#state;
  }

  watch({ token }: LiveToken): () => void {
    if (this.#state === "closed") throw new Error("Live client is closed");
    const entry = this.#tokens.get(token);
    if (entry) entry.refs++;
    else {
      this.#tokens.set(token, { refs: 1, covered: false });
      this.#schedule(this.#debounceMs);
    }
    let watching = true;
    return () => {
      if (!watching) return;
      watching = false;
      const current = this.#tokens.get(token);
      if (!current || --current.refs > 0) return;
      this.#tokens.delete(token);
      if (this.#state !== "closed") this.#schedule(this.#releaseDelayMs);
    };
  }

  onInvalidate(listener: InvalidateListener): () => void {
    this.#invalidateListeners.add(listener);
    return () => this.#invalidateListeners.delete(listener);
  }

  onStateChange(listener: StateListener): () => void {
    this.#stateListeners.add(listener);
    return () => this.#stateListeners.delete(listener);
  }

  invalidate(tags: readonly string[]): void {
    const valid = tags.filter((tag) => TAG.test(tag));
    if (valid.length) this.#notify(this.#invalidateListeners, valid);
  }

  close(): void {
    if (this.#state === "closed") return;
    this.#clearTimer();
    this.#pending?.abort.abort();
    this.#active?.abort.abort();
    this.#pending = this.#active = undefined;
    this.#tokens.clear();
    this.#setState("closed");
  }

  #schedule(delayMs: number): void {
    const due = Date.now() + delayMs;
    if (this.#timer !== undefined && this.#timerDue <= due) return;
    this.#clearTimer();
    this.#timerDue = due;
    this.#timer = setTimeout(() => {
      this.#timer = undefined;
      this.#timerDue = Infinity;
      this.#reconcile();
    }, delayMs);
  }

  #clearTimer(): void {
    if (this.#timer !== undefined) clearTimeout(this.#timer);
    this.#timer = undefined;
    this.#timerDue = Infinity;
  }

  /** Makes the stream match the watched tokens: open-before-close, so coverage never lapses. */
  #reconcile(): void {
    if (this.#state === "closed") return;
    if (!this.#tokens.size) {
      this.#pending?.abort.abort();
      this.#active?.abort.abort();
      this.#pending = this.#active = undefined;
      this.#attempt = 0;
      this.#setState("idle");
      return;
    }
    const wanted = new Set(this.#tokens.keys());
    if (this.#pending && sameSet(this.#pending.tokens, wanted)) return;
    if (!this.#pending && this.#active && sameSet(this.#active.tokens, wanted)) return;
    this.#pending?.abort.abort();

    const covered: string[] = [];
    const fresh: string[] = [];
    for (const [token, entry] of this.#tokens) (entry.covered && this.#active ? covered : fresh).push(token);
    const stream: Stream = { tokens: wanted, abort: new AbortController(), ready: false };
    this.#pending = stream;
    if (!this.#active) this.#setState(this.#state === "reconnecting" ? "reconnecting" : "connecting");
    void this.#run(stream, covered, fresh);
  }

  async #run(stream: Stream, covered: string[], fresh: string[]): Promise<void> {
    let watchdog: ReturnType<typeof setTimeout> | undefined;
    const resetWatchdog = () => {
      if (watchdog !== undefined) clearTimeout(watchdog);
      watchdog = setTimeout(() => stream.abort.abort(new Error("Live stream heartbeat timed out")), this.#heartbeatTimeoutMs);
    };
    try {
      resetWatchdog();
      const response = await this.#fetch(this.#url, {
        method: "POST",
        headers: { ...this.#headers(), "Content-Type": "application/json", Accept: "text/event-stream" },
        body: JSON.stringify({ v: 2, covered, fresh }),
        credentials: "same-origin",
        cache: "no-store",
        signal: stream.abort.signal,
      });
      if (!response.ok || !response.body) throw new Error(`Live stream failed with HTTP ${response.status}`);
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      const parser = new SseParser((event, data) => this.#handle(stream, event, data));
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        resetWatchdog();
        parser.push(decoder.decode(value, { stream: true }));
      }
      throw new Error("Live stream ended");
    } catch (error) {
      if (stream.abort.signal.aborted && stream.abort.signal.reason?.name === "AbortError") return;
      if (stream !== this.#active && stream !== this.#pending) return;
      this.#onError(stream.abort.signal.aborted ? stream.abort.signal.reason : error);
      this.#lost(stream);
    } finally {
      if (watchdog !== undefined) clearTimeout(watchdog);
    }
  }

  #handle(stream: Stream, event: string, data: string): void {
    if (stream !== this.#active && stream !== this.#pending) return;
    try {
      if (event === "ready") {
        const value = JSON.parse(data) as { v?: unknown; rejected?: unknown };
        if (value.v !== 2) throw new TypeError(`Unsupported live protocol version: ${String(value.v)}`);
        this.#ready(stream);
        if (typeof value.rejected === "number" && value.rejected > 0)
          this.#onError(new Error(`${value.rejected} live token(s) were rejected; their queries will refetch`));
      } else if (event === "invalidate" && stream.ready) {
        const value = JSON.parse(data) as { tags?: unknown };
        if (!Array.isArray(value.tags)) throw new TypeError("Invalid invalidate event");
        this.invalidate(value.tags.filter((tag): tag is string => typeof tag === "string"));
      }
    } catch (error) {
      this.#onError(error);
    }
  }

  #ready(stream: Stream): void {
    if (stream !== this.#pending) return;
    stream.ready = true;
    const previous = this.#active;
    this.#active = stream;
    this.#pending = undefined;
    previous?.abort.abort();
    let missing = false;
    for (const [token, entry] of this.#tokens) {
      if (stream.tokens.has(token)) entry.covered = true;
      else missing = true;
    }
    this.#attempt = 0;
    this.#setState("live");
    if (missing) this.#schedule(this.#debounceMs);
  }

  #lost(stream: Stream): void {
    if (stream === this.#active) {
      // Coverage lapsed: everything goes back as fresh, so the server catches it up.
      this.#active = undefined;
      for (const entry of this.#tokens.values()) entry.covered = false;
      this.#pending?.abort.abort();
      this.#pending = undefined;
    } else if (stream === this.#pending) {
      this.#pending = undefined;
    } else return;
    if (!this.#active) this.#setState("reconnecting");
    const base = Math.min(this.#reconnect.max, this.#reconnect.min * 2 ** this.#attempt++);
    this.#clearTimer();
    this.#schedule(base / 2 + Math.random() * (base / 2));
  }

  #setState(state: LiveState): void {
    if (state === this.#state) return;
    this.#state = state;
    this.#notify(this.#stateListeners, state);
  }

  #notify<T>(listeners: Set<(value: T) => void>, value: T): void {
    for (const listener of listeners) {
      try {
        listener(value);
      } catch (error) {
        this.#onError(error);
      }
    }
  }
}

function sameSet(a: ReadonlySet<string>, b: ReadonlySet<string>): boolean {
  if (a.size !== b.size) return false;
  for (const value of a) if (!b.has(value)) return false;
  return true;
}
