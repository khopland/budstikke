package io.github.khopland.budstikke.loadtest;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One browser tab, following the same rules as the JavaScript client: one query, one stream, refetch
 * on invalidation, open the new stream before closing the old one, and present the token as fresh
 * after losing a stream.
 */
final class Tab {
    private final LoadClient load;
    final List<String> tags;
    private final HttpRequest query;
    /** For each tag, the version last fetched, and the last write whose invalidation arrived. */
    private final long[] versions;
    private final long[] notified;
    private String token;
    private boolean fetching;
    private boolean dirty;
    private Stream active;
    private Stream pending;
    private int attempt;
    private boolean closed;

    Tab(LoadClient load, List<String> tags) {
        this.load = load;
        this.tags = tags;
        this.versions = new long[tags.size()];
        this.notified = new long[tags.size()];
        this.query = HttpRequest.newBuilder(load.uri("/api/versions?tags=" + String.join(",", tags))).build();
    }

    synchronized void start() { fetch(); }

    synchronized boolean ready() { return active != null && pending == null; }

    /** Whether the tab was told about, and has fetched, the latest write of every tag. */
    synchronized boolean upToDate() {
        for (int i = 0; i < versions.length; i++) {
            var write = load.lastWrite(tags.get(i));
            if (write != null && (versions[i] < write.version() || notified[i] < write.id())) return false;
        }
        return true;
    }

    /** Moves to a new stream, as when the page starts reading new tags. */
    synchronized boolean move() {
        if (closed || active == null || pending != null) return false;
        open(true);
        return true;
    }

    /** Loses the stream without warning and reconnects after the client's first backoff. */
    synchronized void drop() {
        cancelStreams();
        reconnect();
    }

    synchronized void close() {
        closed = true;
        cancelStreams();
    }

    private void cancelStreams() {
        if (active != null) active.cancel();
        if (pending != null) pending.cancel();
        active = pending = null;
    }

    private void fetch() {
        fetching = true;
        dirty = false;
        load.http.sendAsync(query, HttpResponse.BodyHandlers.ofString()).whenComplete(this::fetched);
    }

    private synchronized void fetched(HttpResponse<String> response, Throwable failure) {
        fetching = false;
        if (closed) return;
        if (failure != null || response.statusCode() != 200) {
            load.failed("query", failure != null ? failure.toString() : "HTTP " + response.statusCode());
            load.later(this::retryFetch, 500);
            return;
        }
        var body = response.body().split(" ");
        for (int i = 0; i < versions.length; i++) versions[i] = Math.max(versions[i], Long.parseLong(body[i]));
        token = response.headers().firstValue("Live-Token").orElseThrow();
        load.refetches.increment();
        if (dirty) fetch();
        if (active == null && pending == null && attempt == 0) open(false);
    }

    private synchronized void retryFetch() { if (!closed && !fetching) fetch(); }

    private void open(boolean covered) {
        pending = new Stream();
        pending.open(covered);
    }

    private void reconnect() {
        long base = Math.min(15_000, 500L << Math.min(attempt++, 5));
        load.later(() -> {
            synchronized (this) { if (!closed && active == null && pending == null) open(false); }
        }, base / 2 + ThreadLocalRandom.current().nextLong(base / 2));
    }

    private synchronized void ready(Stream stream) {
        if (stream != pending) return;
        load.readyLatency.add(System.nanoTime() - stream.openedAt);
        if (active != null) active.cancel();
        active = stream;
        pending = null;
        attempt = 0;
    }

    private synchronized void invalidated(Stream stream, String data) {
        if (stream != active) return;
        long now = System.nanoTime();
        for (int i = 0; i < notified.length; i++) {
            if (!data.contains("\"" + tags.get(i) + "\"")) continue;
            var write = load.lastWrite(tags.get(i));
            if (write == null) continue;
            if (notified[i] < write.id()) {
                notified[i] = write.id();
                load.delivered(write, now);
            }
        }
        if (fetching) dirty = true;
        else fetch();
    }

    private synchronized void lost(Stream stream, String reason) {
        if (closed || (stream != active && stream != pending)) return;
        if (stream.refused) load.refused.increment();
        else load.failed("stream", reason);
        // Like the JavaScript client: losing the active stream voids the covered claim of the pending one.
        if (stream == active) cancelStreams();
        else pending = null;
        if (active == null) reconnect();
    }

    private final class Stream implements Flow.Subscriber<String> {
        private final long openedAt = System.nanoTime();
        private volatile Flow.Subscription subscription;
        private volatile boolean cancelled;
        private boolean refused;
        private String event;
        private long lastLineAt;

        private void open(boolean covered) {
            var tokens = "[\"" + token + "\"]";
            var body = "{\"v\":2,\"covered\":" + (covered ? tokens : "[]") + ",\"fresh\":" + (covered ? "[]" : tokens) + "}";
            load.http.sendAsync(load.subscribe(body), info -> {
                if (info.statusCode() == 200) return HttpResponse.BodySubscribers.fromLineSubscriber(this, ignored -> null, StandardCharsets.UTF_8, null);
                refused = info.statusCode() == 503;
                return HttpResponse.BodySubscribers.replacing(null);
            }).whenComplete((response, failure) -> {
                if (!cancelled) lost(this, failure != null ? failure.toString() : "ended with HTTP " + response.statusCode());
            });
        }

        private void cancel() {
            cancelled = true;
            var current = subscription;
            if (current != null) current.cancel();
        }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            lastLineAt = System.nanoTime();
            if (cancelled) value.cancel();
            else value.request(Long.MAX_VALUE);
        }

        @Override public void onNext(String line) {
            long now = System.nanoTime();
            load.silence.accumulate(now - lastLineAt);
            lastLineAt = now;
            if (line.startsWith("event:")) event = line.substring(6).strip();
            else if (line.startsWith("data:")) {
                if ("invalidate".equals(event)) invalidated(this, line);
                else if (!line.contains("\"rejected\":0")) load.failed("token", line);
                else ready(this);
            }
        }

        @Override public void onError(Throwable failure) {}
        @Override public void onComplete() {}
    }
}
