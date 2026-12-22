package io.github.khopland.budstikke.mvc;

import io.github.khopland.budstikke.LiveHub;
import io.github.khopland.budstikke.LiveSink;
import io.github.khopland.budstikke.Subscription;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** The protocol v2 stream endpoint: {@code POST} tokens, receive {@code ready} and {@code invalidate} events. */
@RestController
public final class LiveController implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(LiveController.class);
    private static final AtomicLong NEXT_WARNING = new AtomicLong();

    private final LiveHub hub;
    private final LiveSubjectResolver subjects;
    private final BudstikkeProperties properties;
    private final BridgeMetrics metrics;
    /** Not the application's mapper: its naming strategy or inclusion rules would change the protocol. */
    private final JsonMapper json = JsonMapper.shared();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        var thread = new Thread(runnable, "budstikke-heartbeats");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<Stream> streams = ConcurrentHashMap.newKeySet();
    private volatile boolean running;
    private final AtomicLong nextProbe = new AtomicLong(System.nanoTime());

    /** The subscribe request body. */
    public record SubscribeRequest(Integer v, List<String> covered, List<String> fresh) {}

    LiveController(LiveHub hub, LiveSubjectResolver subjects, BudstikkeProperties properties,
                   BridgeMetrics metrics) {
        this.hub = hub;
        this.subjects = subjects;
        this.properties = properties;
        this.metrics = metrics;
    }

    @PostMapping(path = "${budstikke.endpoint:/budstikke/live}",
        consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(HttpServletRequest request) throws IOException {
        var body = readBody(request);
        if (body == null || body.v() == null || body.v() != 2)
            throw badRequest("Unsupported protocol version; expected {\"v\":2,...}");
        var covered = body.covered() == null ? List.<String>of() : body.covered();
        var fresh = body.fresh() == null ? List.<String>of() : body.fresh();

        var stream = new Stream(new SseEmitter(properties.getConnectionTimeout().toMillis()));
        synchronized (streams) {
            if (!running) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Shutting down");
            if (streams.size() >= properties.getMaxConnections()) {
                probe();
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Too many live streams");
            }
            streams.add(stream);
        }
        try {
            stream.start(covered, fresh, subjects.subject(request));
        } catch (IllegalArgumentException invalid) {
            stream.close();
            throw badRequest(invalid.getMessage());
        } catch (RuntimeException | Error failure) {
            stream.close();
            throw failure;
        }
        metrics.opened();
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .header("X-Accel-Buffering", "no")
            .body(stream.emitter);
    }

    /**
     * Writes to every stream now, at most once a second. A closed connection shows only when writing to
     * it fails, usually the second time, so without this the streams lost in a proxy restart would keep
     * their clients from reconnecting for two heartbeat intervals.
     */
    private void probe() {
        long now = System.nanoTime(), next = nextProbe.get();
        if (now - next >= 0 && nextProbe.compareAndSet(next, now + TimeUnit.SECONDS.toNanos(1)))
            streams.forEach(Stream::beat);
    }

    /** The number of streams open on this node. */
    public int streamCount() { return streams.size(); }

    @Override public void start() { running = true; }
    @Override public boolean isRunning() { return running; }

    /**
     * Ends every stream and refuses new ones. In the default phase this comes before the web server's
     * graceful shutdown, which would otherwise wait for the streams until it times out.
     */
    @Override
    public void stop() {
        synchronized (streams) { running = false; }
        streams.forEach(stream -> {
            stream.close();
            try { stream.emitter.complete(); } catch (IllegalStateException ignored) {}
        });
    }

    @PreDestroy
    public void shutdown() {
        stop();
        scheduler.shutdownNow();
    }

    /**
     * Reads the body itself, so the size limit holds before anything is parsed, also for chunked
     * requests that declare no length.
     */
    private SubscribeRequest readBody(HttpServletRequest request) throws IOException {
        int max = properties.getMaxRequestBytes();
        if (request.getContentLengthLong() > max) throw tooLarge();
        byte[] bytes;
        try (InputStream input = request.getInputStream()) {
            bytes = input.readNBytes((int) Math.min(Integer.MAX_VALUE - 8L, max + 1L));
        }
        if (bytes.length > max) throw tooLarge();
        try {
            return json.readValue(bytes, SubscribeRequest.class);
        } catch (JacksonException malformed) {
            throw badRequest("Malformed subscribe request");
        }
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Subscribe request is too large");
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private enum Signal { READY, WAKE, HEARTBEAT }

    /**
     * One open stream. The hub's threads only touch {@code pending} and offer signals, so a slow
     * client never blocks publishers; a single virtual thread writes to the response.
     */
    private final class Stream implements LiveSink {
        private final SseEmitter emitter;
        private final LinkedBlockingQueue<Signal> signals = new LinkedBlockingQueue<>();
        private final Set<String> pending = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean wakeQueued = new AtomicBoolean();
        private final AtomicBoolean heartbeatQueued = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile int rejected;
        private volatile Subscription subscription = () -> {};
        private volatile ScheduledFuture<?> heartbeat;
        private volatile Thread writer;

        private Stream(SseEmitter emitter) { this.emitter = emitter; }

        private void start(List<String> covered, List<String> fresh, String subject) {
            emitter.onCompletion(this::close);
            emitter.onTimeout(() -> { close(); emitter.complete(); });
            emitter.onError(ignored -> close());
            subscription = hub.open(covered, fresh, subject, this);
            long interval = properties.getHeartbeatInterval().toMillis();
            heartbeat = scheduler.scheduleAtFixedRate(this::beat, interval, interval, TimeUnit.MILLISECONDS);
            writer = Thread.ofVirtual().name("budstikke-stream").start(this::write);
        }

        private void beat() {
            if (heartbeatQueued.compareAndSet(false, true)) signals.offer(Signal.HEARTBEAT);
        }

        @Override
        public void ready(int rejected) {
            this.rejected = rejected;
            if (rejected > 0) metrics.tokensRejected(rejected);
            signals.offer(Signal.READY);
        }

        @Override
        public void invalidate(Set<String> tags) {
            if (closed.get()) return;
            pending.addAll(tags);
            if (wakeQueued.compareAndSet(false, true)) signals.offer(Signal.WAKE);
        }

        private void write() {
            try {
                while (!closed.get()) {
                    switch (signals.take()) {
                        case READY -> emitter.send(SseEmitter.event().name("ready")
                            .data(json.writeValueAsString(new Ready(2, rejected)), MediaType.TEXT_PLAIN));
                        case HEARTBEAT -> {
                            heartbeatQueued.set(false);
                            emitter.send(SseEmitter.event().comment("heartbeat"));
                        }
                        case WAKE -> {
                            Thread.sleep(properties.getCoalesceWindow());
                            wakeQueued.set(false);
                            var batch = new TreeSet<String>();
                            for (var tag : pending) if (pending.remove(tag)) batch.add(tag);
                            if (batch.isEmpty()) continue;
                            emitter.send(SseEmitter.event().name("invalidate")
                                .data(json.writeValueAsString(new Invalidate(new ArrayList<>(batch))), MediaType.TEXT_PLAIN));
                            metrics.delivered();
                        }
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (IOException | IllegalStateException failure) {
                fail(failure);
            }
        }

        private void fail(Throwable failure) {
            metrics.dropped();
            long now = System.nanoTime(), next = NEXT_WARNING.get();
            if (now >= next && NEXT_WARNING.compareAndSet(next, now + TimeUnit.MINUTES.toNanos(1)))
                LOG.debug("Closing live stream after write failure: {}", failure.getMessage());
            close();
            try { emitter.completeWithError(failure); } catch (IllegalStateException ignored) {}
        }

        private void close() {
            if (!closed.compareAndSet(false, true)) return;
            subscription.close();
            var beat = heartbeat;
            if (beat != null) beat.cancel(false);
            var thread = writer;
            if (thread != null) thread.interrupt();
            pending.clear();
            if (streams.remove(this) && thread != null) metrics.closed();
        }
    }

    private record Ready(int v, int rejected) {}
    private record Invalidate(List<String> tags) {}
}
