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
  /** The stream endpoint. Default `/budstikke/live`. */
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
  /**
   * The most tokens and distinct tags sent on one stream. Default 256 and 1024, the server's
   * defaults. Past them, the most recently watched tokens are kept and the rest are reported through
   * `onError` and do not update live.
   */
  maxTokensPerStream?: number;
  maxTagsPerStream?: number;
  /** Reconnect backoff bounds. Default 500 ms to 15000 ms, with jitter. */
  reconnectDelayMs?: { readonly min: number; readonly max: number };
  /** Reports stream failures, rejected tokens and isolated listener failures. */
  onError?: (error: unknown) => void;
}

/** Options for {@link Live.watch}. */
export interface WatchOptions {
  /**
   * A {@link Live.mark} taken before the request that returned the token was sent. With it, a token
   * whose tags the open stream already covers is taken over without opening a new stream, which is
   * what happens on almost every refetch.
   */
  readonly since?: number;
}

/** The browser side of protocol v2: one stream per page that follows the tokens being watched. */
export interface Live {
  readonly state: LiveState;
  /**
   * Subscribes to a token's tags until the returned function is called. Watching the same token
   * twice is reference-counted.
   */
  watch(token: LiveToken, options?: WatchOptions): () => void;
  /**
   * An opaque position in this client's event history. Take one just before sending a query request
   * and pass it to {@link Live.watch} as `since`.
   */
  mark(): number;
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
  readonly tags: readonly string[];
  /** Covered by the active, ready stream: the server catches up only the last moments when it moves. */
  covered: boolean;
}

interface Stream {
  readonly tokens: ReadonlySet<string>;
  readonly tags: ReadonlySet<string>;
  readonly abort: AbortController;
  ready: boolean;
  /** Ready with no rejected tokens, so every tag in `tags` is really subscribed on the server. */
  complete: boolean;
  /** The mark at which the stream became ready. */
  readyMark: number;
  /** When the stream became ready, in epoch milliseconds. */
  readyAt: number;
}

interface Selection {
  readonly tokens: Set<string>;
  readonly tags: Set<string>;
  readonly left: number;
}

/** The server refuses these subscribe requests for what they contain; resending them cannot help. */
const PERMANENT_STATUSES = new Set([400, 413]);

class PermanentStreamError extends Error {}

class LiveClient implements Live {
  readonly #url: string;
  readonly #fetch: typeof fetch;
  readonly #headers: () => Record<string, string>;
  readonly #debounceMs: number;
  readonly #releaseDelayMs: number;
  readonly #heartbeatTimeoutMs: number;
  readonly #reconnect: { readonly min: number; readonly max: number };
  readonly #maxTokens: number;
  readonly #maxTags: number;
  readonly #onError: (error: unknown) => void;
  readonly #tokens = new Map<string, Entry>();
  /** For each tag of the active stream, the mark of its latest invalidation. */
  readonly #lastInvalidated = new Map<string, number>();
  #mark = 0;
  #reportedLeft = 0;
  readonly #invalidateListeners = new Set<InvalidateListener>();
  readonly #stateListeners = new Set<StateListener>();
  #active: Stream | undefined;
  #pending: Stream | undefined;
  #timer: ReturnType<typeof setTimeout> | undefined;
  #timerDue = Infinity;
  #attempt = 0;
  /** Consecutive streams that became ready with rejected tokens. */
  #rejections = 0;
  /** No stream is opened before this time, in epoch milliseconds. */
  #notBefore = 0;
  #state: LiveState = "idle";

  constructor(options: LiveOptions) {
    this.#url = options.url ?? "/budstikke/live";
    this.#fetch = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
    this.#headers = options.headers ?? (() => ({}));
    this.#debounceMs = options.debounceMs ?? 50;
    this.#releaseDelayMs = options.releaseDelayMs ?? 2_000;
    this.#heartbeatTimeoutMs = options.heartbeatTimeoutMs ?? 45_000;
    this.#reconnect = options.reconnectDelayMs ?? { min: 500, max: 15_000 };
    this.#maxTokens = options.maxTokensPerStream ?? 256;
    this.#maxTags = options.maxTagsPerStream ?? 1024;
    this.#onError = options.onError ?? (() => {});
  }

  get state(): LiveState {
    return this.#state;
  }

  watch({ token, tags }: LiveToken, options: WatchOptions = {}): () => void {
    if (this.#state === "closed") throw new Error("Live client is closed");
    const entry = this.#tokens.get(token);
    if (entry) entry.refs++;
    else {
      const covered = this.#takeOver(tags, options.since);
      this.#tokens.set(token, { refs: 1, tags: [...tags], covered });
      if (!covered) this.#schedule(this.#debounceMs);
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

  mark(): number {
    return this.#mark;
  }

  invalidate(tags: readonly string[]): void {
    const valid = tags.filter((tag) => TAG.test(tag));
    if (!valid.length) return;
    const mark = ++this.#mark;
    const tracked = this.#active?.tags;
    for (const tag of valid) if (tracked?.has(tag)) this.#lastInvalidated.set(tag, mark);
    this.#notify(this.#invalidateListeners, valid);
  }

  /**
   * Whether the active stream already covers a token read after `since`. It does when the stream was
   * ready before the request was sent and subscribes to every tag: the server registered those tags
   * before it read the data, so every later write reaches this client on that stream. Invalidations
   * that arrived while the response was in flight are delivered again once the caller has recorded
   * the token, because its listeners may not have known the token yet.
   */
  #takeOver(tags: readonly string[], since: number | undefined): boolean {
    const stream = this.#active;
    if (since === undefined || this.#pending || !stream?.complete || since < stream.readyMark) return false;
    if (!tags.every((tag) => stream.tags.has(tag))) return false;
    const missed = tags.filter((tag) => (this.#lastInvalidated.get(tag) ?? -1) > since);
    if (missed.length)
      queueMicrotask(() => {
        if (this.#state !== "closed") this.invalidate(missed);
      });
    return true;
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
    const wait = this.#notBefore - Date.now();
    if (wait > 0) return this.#schedule(wait);
    const wanted = this.#select();
    this.#reportLeft(wanted.left);
    if (this.#pending && sameSet(this.#pending.tokens, wanted.tokens)) return;
    if (!this.#pending && this.#active && this.#serves(this.#active, wanted)) return;
    this.#pending?.abort.abort();

    const covered: string[] = [];
    const fresh: string[] = [];
    for (const [token, entry] of this.#tokens)
      if (wanted.tokens.has(token)) (entry.covered && this.#active ? covered : fresh).push(token);
    const stream: Stream = {
      tokens: wanted.tokens,
      tags: wanted.tags,
      abort: new AbortController(),
      ready: false,
      complete: false,
      readyMark: Infinity,
      readyAt: 0,
    };
    this.#pending = stream;
    if (!this.#active) this.#setState(this.#state === "reconnecting" ? "reconnecting" : "connecting");
    void this.#run(stream, covered, fresh);
  }

  /** The most recently watched tokens that fit the stream limits. */
  #select(): Selection {
    const tokens = new Set<string>();
    const tags = new Set<string>();
    let left = 0;
    for (const [token, entry] of [...this.#tokens].reverse()) {
      const added = entry.tags.filter((tag) => !tags.has(tag));
      if (tokens.size >= this.#maxTokens || tags.size + added.length > this.#maxTags) {
        left++;
        continue;
      }
      tokens.add(token);
      for (const tag of added) tags.add(tag);
    }
    return { tokens, tags, left };
  }

  /** The active stream needs no replacement: it covers every wanted token and no unwanted tag. */
  #serves(stream: Stream, wanted: Selection): boolean {
    for (const token of wanted.tokens) if (!this.#tokens.get(token)!.covered) return false;
    return sameSet(stream.tags, wanted.tags);
  }

  #reportLeft(left: number): void {
    if (left > this.#reportedLeft)
      this.#onError(new Error(`${left} live token(s) exceed the stream limits; their queries will not update live`));
    this.#reportedLeft = left;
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
      if (PERMANENT_STATUSES.has(response.status))
        throw new PermanentStreamError(`Live stream refused with HTTP ${response.status}; not retrying until the watched queries change`);
      if (!response.ok || !response.body) throw new Error(`Live stream failed with HTTP ${response.status}`);
      const contentType = response.headers.get("Content-Type");
      if (contentType && !/^text\/event-stream\b/i.test(contentType))
        throw new Error(`Live stream endpoint answered with ${contentType} instead of text/event-stream`);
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
      this.#lost(stream, !(error instanceof PermanentStreamError));
    } finally {
      if (watchdog !== undefined) clearTimeout(watchdog);
      // Frees the connection when the response was refused without reading its body.
      stream.abort.abort();
    }
  }

  #handle(stream: Stream, event: string, data: string): void {
    if (stream !== this.#active && stream !== this.#pending) return;
    try {
      if (event === "ready") {
        const value = JSON.parse(data) as { v?: unknown; rejected?: unknown };
        if (value.v !== 2) throw new TypeError(`Unsupported live protocol version: ${String(value.v)}`);
        const rejected = typeof value.rejected === "number" ? value.rejected : 0;
        this.#ready(stream, rejected === 0);
        if (rejected > 0)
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

  #ready(stream: Stream, complete: boolean): void {
    if (stream !== this.#pending) return;
    stream.ready = true;
    stream.complete = complete;
    stream.readyMark = ++this.#mark;
    stream.readyAt = Date.now();
    this.#lastInvalidated.clear();
    const previous = this.#active;
    this.#active = stream;
    this.#pending = undefined;
    previous?.abort.abort();
    let missing = false;
    for (const [token, entry] of this.#tokens) {
      // Coverage is always relative to the active stream; the previous one is gone.
      entry.covered = stream.tokens.has(token);
      if (!entry.covered) missing = true;
    }
    // One rejection is ordinary, such as an expired token, and heals with the refetch. When the
    // fresh tokens are rejected too, the server cannot verify its own tokens: slow the refetches down.
    if (complete) this.#rejections = 0;
    else if (++this.#rejections > 1) this.#notBefore = Date.now() + this.#backoff(this.#rejections - 2);
    this.#setState("live");
    if (missing) this.#schedule(this.#debounceMs);
  }

  #lost(stream: Stream, retry: boolean): void {
    if (stream === this.#active) {
      // A stream that dies right after it became ready counts as another failed attempt.
      if (Date.now() - stream.readyAt >= this.#reconnect.max) this.#attempt = 0;
      // Coverage lapsed: everything goes back as fresh, so the server catches it up.
      this.#active = undefined;
      this.#lastInvalidated.clear();
      for (const entry of this.#tokens.values()) entry.covered = false;
      this.#pending?.abort.abort();
      this.#pending = undefined;
    } else if (stream === this.#pending) {
      this.#pending = undefined;
    } else return;
    if (!this.#active) this.#setState("reconnecting");
    // A refused request is sent again only when the watched tokens change and #reconcile runs.
    if (!retry) return;
    this.#clearTimer();
    this.#schedule(this.#backoff(this.#attempt++));
  }

  #backoff(attempt: number): number {
    const base = Math.min(this.#reconnect.max, this.#reconnect.min * 2 ** attempt);
    return base / 2 + Math.random() * (base / 2);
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
