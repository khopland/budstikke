package io.github.khopland.budstikke.loadtest;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;

/** Runs every phase against a deployment and checks after each one that no tab was left stale. */
final class LoadClient {
    /** The tag every tab reads. */
    private static final String SHARED = "shared";
    private static final Duration MOVING = Duration.ofSeconds(20);
    private static final Duration SETTLE = Duration.ofSeconds(30);

    /** A write in flight or done. {@code version} is zero until the response arrived. */
    record Write(long id, long at, long version, Samples latency) {}

    private final Options options;
    final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .executor(Executors.newVirtualThreadPerTaskExecutor()).connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private final List<Tab> tabs = new ArrayList<>();
    private final Map<String, Write> writes = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> failures = new ConcurrentHashMap<>();
    private final Semaphore openWrites = new Semaphore(1_000);
    private final Random random = new Random(42);
    private final StringBuilder report = new StringBuilder();
    private volatile Samples latency = new Samples();
    private long nextWrite;
    private int nextTag;
    /** Streams that became ready in the last phase. */
    private int moved;
    private boolean passed = true;

    volatile Samples readyLatency = new Samples();
    final LongAdder refetches = new LongAdder();
    final LongAdder refused = new LongAdder();
    /** The longest time any stream went without a single line. */
    final LongAccumulator silence = new LongAccumulator(Math::max, 0);

    LoadClient(Options options) {
        this.options = options;
        for (int i = 0; i < options.tabs(); i++) {
            int first = random.nextInt(options.tags()), second = (first + 1 + random.nextInt(options.tags() - 1)) % options.tags();
            tabs.add(new Tab(this, List.of(SHARED, "tag:" + first, "tag:" + second)));
        }
    }

    /** Returns whether every check passed. */
    boolean run() throws Exception {
        print("%s", options);
        var idle = stats(true);
        printStats("idle", idle, null, 0);

        phase("open: every tab fetches and subscribes at once", () -> tabs.forEach(Tab::start));

        if (options.cap() > 0) fillToCap();

        phase("steady: %d writes/s for %d s".formatted(options.writes(), options.steady().toSeconds()),
            () -> writeFor(options.steady(), () -> {}));
        var steady = latency;
        if (options.maxP99().toMillis() > 0)
            check(steady.percentileMillis(99) <= options.maxP99().toMillis(), "steady p99 is at most %d ms".formatted(options.maxP99().toMillis()));

        phase("fan-out: 5 writes that every tab reads", () -> {
            for (int i = 0; i < 5; i++) {
                write(SHARED);
                await(this::settled, SETTLE);
            }
        });

        phase("moving: %d streams/s replaced while writing".formatted(options.moves()),
            () -> {
            double[] due = {0};
            writeFor(options.steady().compareTo(MOVING) < 0 ? options.steady() : MOVING, () -> {
                for (due[0] += (double) options.moves() / options.writes(); due[0] >= 1; due[0]--)
                    tabs.get(random.nextInt(tabs.size())).move();
            });
        });
        check(moved > 0, "tabs could move to a new stream");

        phase("reconnect: every stream drops at once while writing", () -> {
            tabs.forEach(Tab::drop);
            writeFor(Duration.ofSeconds(5), () -> {});
        });

        tabs.forEach(Tab::close);
        long closedAt = System.nanoTime();
        check(await(() -> stats(false).stream().allMatch(node -> node.get("streams") == 0), options.cleanup()),
            "nodes release every stream within %d s".formatted(options.cleanup().toSeconds()));
        print("released after %.1f s", (System.nanoTime() - closedAt) / 1e9);
        printStats("closed", stats(true), null, 0);

        print("longest silence on a stream: %.1f s", silence.get() / 1e9);
        check(silence.get() < TimeUnit.SECONDS.toNanos(45), "no stream was silent for 45 s, when browsers give up on it");
        check(failures.isEmpty(), "no unexpected failures " + failures);
        print("%s", passed ? "PASSED" : "FAILED");
        if (options.out() != null) Files.writeString(options.out(), report);
        timer.shutdownNow();
        http.shutdownNow();
        return passed;
    }

    private interface Step { void run() throws Exception; }

    private void phase(String name, Step step) throws Exception {
        latency = new Samples();
        readyLatency = new Samples();
        refetches.reset();
        refused.reset();
        var before = stats(false);
        long startedAt = System.nanoTime();
        print("%n== %s", name);
        step.run();
        long loadedFor = System.nanoTime() - startedAt;
        boolean settled = await(this::settled, SETTLE);
        long nanos = System.nanoTime() - startedAt;
        print("took %.1f s, the last %.1f s of it to settle", nanos / 1e9, (nanos - loadedFor) / 1e9);
        if (readyLatency.size() > 0) print("subscribe to ready:    %s", readyLatency);
        if (latency.size() > 0) print("write to invalidation: %s", latency);
        print("queries: %d, subscribes refused with 503 and retried: %d", refetches.sum(), refused.sum());
        printStats("usage", stats(false), before, nanos);
        moved = readyLatency.size();
        long stale = tabs.stream().filter(tab -> !tab.upToDate()).count(), closed = tabs.stream().filter(tab -> !tab.ready()).count();
        check(settled, "every tab is live and saw every tag's latest write (%d stale, %d not live)".formatted(stale, closed));
    }

    private boolean settled() { return tabs.stream().allMatch(tab -> tab.ready() && tab.upToDate()) && openWrites.availablePermits() == 1_000; }

    /** Writes at a fixed rate that does not slow down with the server, cycling through the tags. */
    private void writeFor(Duration duration, Runnable alongside) throws InterruptedException {
        long interval = TimeUnit.SECONDS.toNanos(1) / options.writes(), start = System.nanoTime();
        for (long i = 0; i * interval < duration.toNanos(); i++) {
            TimeUnit.NANOSECONDS.sleep(start + i * interval - System.nanoTime());
            write("tag:" + nextTag);
            nextTag = (nextTag + 1) % options.tags();
            alongside.run();
        }
    }

    private void write(String tag) throws InterruptedException {
        openWrites.acquire();
        var write = new Write(++nextWrite, System.nanoTime(), 0, latency);
        writes.put(tag, write);
        var request = HttpRequest.newBuilder(uri("/api/versions?tag=" + tag)).POST(HttpRequest.BodyPublishers.noBody()).build();
        http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).whenComplete((response, failure) -> {
            if (failure != null || response.statusCode() != 200) failed("write", failure != null ? failure.toString() : "HTTP " + response.statusCode());
            else writes.computeIfPresent(tag, (ignored, current) -> current.id() != write.id() ? current
                : new Write(write.id(), write.at(), Long.parseLong(response.body()), write.latency()));
            openWrites.release();
        });
    }

    /** Fills every node with plain streams until it refuses one, and frees them again. */
    private void fillToCap() throws Exception {
        print("%n== cap: fill every node up to %d streams", options.cap());
        var before = stats(false);
        var filler = new ArrayList<InputStream>();
        for (var node : options.nodes()) {
            var token = http.send(HttpRequest.newBuilder(node.resolve("/api/versions?tags=" + SHARED)).build(), HttpResponse.BodyHandlers.discarding())
                .headers().firstValue("Live-Token").orElseThrow();
            var request = HttpRequest.newBuilder(node.resolve("/budstikke/live")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"v\":2,\"fresh\":[\"" + token + "\"]}")).build();
            for (int status = 200, opened = 0; status == 200 && opened <= options.cap(); opened++) {
                var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                status = response.statusCode();
                if (status == 200) filler.add(response.body());
                else check(status == 503, "node %s refuses more with 503 (HTTP %d)".formatted(node, status));
            }
        }
        var full = stats(true);
        printStats("at cap", full, null, 0);
        check(full.stream().allMatch(node -> node.get("streams") == options.cap()), "every node holds exactly %d streams".formatted(options.cap()));
        for (var stream : filler) stream.close();
        long expected = before.stream().mapToLong(node -> node.get("streams")).sum(), closedAt = System.nanoTime();
        check(await(() -> stats(false).stream().mapToLong(node -> node.get("streams")).sum() == expected, options.cleanup()),
            "the extra streams are released");
        print("released after %.1f s", (System.nanoTime() - closedAt) / 1e9);
    }

    Write lastWrite(String tag) { return writes.get(tag); }

    void delivered(Write write, long now) { write.latency().add(now - write.at()); }

    void failed(String kind, String reason) {
        failures.computeIfAbsent(kind + ": " + reason, ignored -> new LongAdder()).increment();
    }

    void later(Runnable task, long millis) { if (!timer.isShutdown()) timer.schedule(task, millis, TimeUnit.MILLISECONDS); }

    URI uri(String path) { return options.url().resolve(path); }

    HttpRequest subscribe(String body) {
        return HttpRequest.newBuilder(uri("/budstikke/live")).header("Content-Type", "application/json")
            .header("Accept", "text/event-stream").POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private List<Map<String, Long>> stats(boolean gc) {
        var all = new ArrayList<Map<String, Long>>();
        for (var node : options.nodes()) {
            try {
                var body = http.send(HttpRequest.newBuilder(node.resolve("/stats?gc=" + gc)).build(), HttpResponse.BodyHandlers.ofString()).body();
                var stats = new HashMap<String, Long>();
                body.lines().map(line -> line.split("=")).forEach(pair -> stats.put(pair[0], Long.parseLong(pair[1])));
                all.add(stats);
            } catch (IOException failure) {
                throw new IllegalStateException("No stats from " + node, failure);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        return all;
    }

    private void printStats(String label, List<Map<String, Long>> now, List<Map<String, Long>> before, long nanos) {
        for (int i = 0; i < now.size(); i++) {
            var node = now.get(i);
            var line = new StringBuilder("%s, node %d: %d streams, heap %d MB".formatted(label, i + 1, node.get("streams"), node.get("heapBytes") >> 20));
            if (node.containsKey("rssBytes")) line.append(", RSS %d MB".formatted(node.get("rssBytes") >> 20));
            if (node.containsKey("fds")) line.append(", %d file descriptors".formatted(node.get("fds")));
            if (before != null && node.containsKey("cpuNanos"))
                line.append(", CPU %.2f cores".formatted((node.get("cpuNanos") - before.get(i).get("cpuNanos")) / (double) nanos));
            print("%s", line);
        }
    }

    private static boolean await(BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) return false;
            Thread.sleep(20);
        }
        return true;
    }

    private void check(boolean ok, String what) {
        passed &= ok;
        print("[%s] %s", ok ? "ok" : "FAIL", what);
    }

    private void print(String format, Object... args) {
        var line = format.formatted(args);
        System.out.println(line);
        report.append(line).append('\n');
    }
}
