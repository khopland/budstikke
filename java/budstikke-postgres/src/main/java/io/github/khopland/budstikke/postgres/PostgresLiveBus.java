package io.github.khopland.budstikke.postgres;

import io.github.khopland.budstikke.InMemoryBus;
import io.github.khopland.budstikke.LiveBus;
import io.github.khopland.budstikke.Subscription;
import io.github.khopland.budstikke.Tags;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Broadcasts invalidated tags to every node over one Postgres {@code LISTEN}/{@code NOTIFY} channel.
 * Local delivery never depends on Postgres; messages a node published itself are ignored when they
 * come back.
 *
 * <p>The bus keeps two connections open, one listening and one sending, each used by a thread of its
 * own. {@link #publish} only queues: it runs after commit but while the writing request still holds
 * its connection, so taking another one from the same pool there would deadlock the pool under load.
 *
 * <p>Notifications are not durable, so two things are done after a failure. Tags this node could not
 * send are kept (up to {@value #MAX_UNSENT_TAGS} tags) and retried until they are sent; past that
 * limit, a gap message tells every node to treat all of its tags as stale. And every time this node
 * starts listening, it reports a {@linkplain #subscribeGaps gap} for what it may have missed.
 */
public final class PostgresLiveBus implements LiveBus, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(PostgresLiveBus.class);
    private static final Pattern CHANNEL = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}");
    /** The most tags waiting to be sent. */
    static final int MAX_UNSENT_TAGS = 10_000;
    /** Postgres refuses payloads of 8,000 bytes or more; this leaves room for the envelope. Tags are ASCII. */
    private static final int MAX_TAG_BYTES_PER_MESSAGE = 7_500;
    private static final long RETRY_DELAY_MILLIS = 1_000;
    /** How long one wait for notifications lasts, and so how long closing may wait for the listener. */
    private static final int POLL_MILLIS = 500;
    /** How long the listening connection may be silent before it is checked. */
    private static final long CHECK_AFTER_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final int QUERY_TIMEOUT_SECONDS = 5;
    /** How long closing waits for queued tags to be sent. */
    private static final long CLOSE_TIMEOUT_MILLIS = 2_000;

    /** The connection state, for health checks. */
    public enum State { CONNECTING, UP, DEGRADED, CLOSED }

    /** Opens a new connection. */
    @FunctionalInterface
    interface Connections { Connection open() throws SQLException; }

    private final Connections connections;
    private final ObjectMapper json;
    private final String channel;
    private final PostgresBridgeMetrics metrics;
    private final String nodeId = UUID.randomUUID().toString();
    private final InMemoryBus local = new InMemoryBus();
    private final CopyOnWriteArrayList<Runnable> gapListeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object unsentLock = new Object();
    private final LinkedHashSet<String> unsent = new LinkedHashSet<>();
    private boolean unsentOverflowed;
    private final Thread listener;
    private final Thread sender;
    private volatile Connection sending;
    private volatile boolean listening;
    private volatile boolean listenFailed;
    private volatile boolean sendFailed;
    private boolean poolerReported;

    /**
     * Starts a bus that keeps two connections from {@code dataSource} open until it is closed. Prefer a
     * DataSource that opens new connections (such as {@code PGSimpleDataSource}) over the
     * application's pool, which would lose two of its connections to the bus.
     */
    public PostgresLiveBus(DataSource dataSource, String channel) {
        this(Objects.requireNonNull(dataSource, "dataSource")::getConnection, JsonMapper.shared(), channel, PostgresBridgeMetrics.NONE);
    }

    PostgresLiveBus(Connections connections, ObjectMapper json, String channel, PostgresBridgeMetrics metrics) {
        this.connections = connections;
        this.json = json;
        this.channel = requireChannel(channel);
        this.metrics = metrics;
        metrics.state(this);
        this.listener = Thread.ofPlatform().daemon().name("budstikke-postgres-listener").unstarted(this::listenLoop);
        this.sender = Thread.ofPlatform().daemon().name("budstikke-postgres-sender").unstarted(this::sendLoop);
        listener.start();
        sender.start();
    }

    static String requireChannel(String channel) {
        if (channel == null || !CHANNEL.matcher(channel).matches())
            throw new IllegalArgumentException("The Postgres channel must match " + CHANNEL + ": " + channel);
        return channel;
    }

    public State state() {
        if (closed.get()) return State.CLOSED;
        if (listenFailed || sendFailed) return State.DEGRADED;
        return listening ? State.UP : State.CONNECTING;
    }

    @Override
    public void publish(Set<String> tags) {
        ensureOpen();
        if (tags.isEmpty()) return;
        local.publish(tags);
        synchronized (unsentLock) {
            enqueue(tags);
            unsentLock.notifyAll();
        }
    }

    @Override
    public Subscription subscribe(Consumer<Set<String>> listener) {
        ensureOpen();
        return local.subscribe(listener);
    }

    @Override
    public Subscription subscribeGaps(Runnable listener) {
        ensureOpen();
        gapListeners.add(listener);
        return () -> gapListeners.remove(listener);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        synchronized (unsentLock) { unsentLock.notifyAll(); }
        listener.interrupt(); // Ends a retry delay; a wait for notifications ends by itself.
        try {
            sender.join(CLOSE_TIMEOUT_MILLIS);
            listener.join(CLOSE_TIMEOUT_MILLIS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        sender.interrupt();
        var stuck = sending;
        if (stuck != null) discard(stuck);
    }

    // Sending

    /** Queues tags for the sender thread. Must hold {@link #unsentLock}. */
    private void enqueue(Collection<String> tags) {
        if (unsentOverflowed) return; // The gap message still to be sent covers these too.
        unsent.addAll(tags);
        if (unsent.size() > MAX_UNSENT_TAGS) {
            unsentOverflowed = true;
            unsent.clear();
        }
    }

    /** Takes as many queued tags as fit in one notification. Must hold {@link #unsentLock}. */
    private List<String> nextBatch() {
        var batch = new ArrayList<String>();
        int bytes = 0;
        for (var tags = unsent.iterator(); tags.hasNext(); ) {
            var tag = tags.next();
            bytes += tag.length() + 3; // Quotes and a comma.
            if (bytes > MAX_TAG_BYTES_PER_MESSAGE) break;
            batch.add(tag);
            tags.remove();
        }
        return batch;
    }

    /** Sends what is queued, one batch at a time, until the bus closes. Runs on its own thread. */
    private void sendLoop() {
        try {
            while (true) {
                List<String> batch;
                boolean gap;
                synchronized (unsentLock) {
                    while (unsent.isEmpty() && !unsentOverflowed) {
                        if (closed.get()) return;
                        unsentLock.wait();
                    }
                    gap = unsentOverflowed;
                    unsentOverflowed = false;
                    batch = nextBatch();
                }
                if (send(new Envelope(nodeId, batch, gap))) continue;
                synchronized (unsentLock) {
                    if (gap) {
                        unsentOverflowed = true;
                        unsent.clear();
                    } else enqueue(batch);
                    if (closed.get()) return;
                    unsentLock.wait(RETRY_DELAY_MILLIS);
                }
            }
        } catch (InterruptedException closing) {
            Thread.currentThread().interrupt();
        } finally {
            closeSending();
        }
    }

    private boolean send(Envelope envelope) {
        try {
            var payload = json.writeValueAsString(envelope);
            boolean reused = sending != null;
            try {
                sendNotification(payload);
            } catch (SQLException failure) {
                if (!reused) throw failure;
                sendNotification(payload); // The idle connection had been closed: try a new one at once.
            }
            metrics.published();
            if (sendFailed) LOG.info("Sending invalidations through Postgres again");
            sendFailed = false;
            return true;
        } catch (SQLException | RuntimeException failure) {
            metrics.failure();
            if (!sendFailed && !closed.get())
                LOG.warn("Could not send invalidations through Postgres; retrying: {}", failure.toString());
            sendFailed = true;
            return false;
        }
    }

    private void sendNotification(String payload) throws SQLException {
        try {
            if (sending == null) sending = open();
            try (var statement = sending.prepareStatement("SELECT pg_notify(?, ?)")) {
                statement.setString(1, channel);
                statement.setString(2, payload);
                statement.execute();
            }
        } catch (SQLException | RuntimeException failure) {
            closeSending();
            throw failure;
        }
    }

    private void closeSending() {
        var connection = sending;
        sending = null;
        if (connection != null) discard(connection);
    }

    // Receiving

    private void listenLoop() {
        while (!closed.get()) {
            Connection connection = null;
            try {
                connection = open();
                listen(connection);
            } catch (SQLException | RuntimeException failure) {
                if (closed.get()) return;
                metrics.failure();
                if (!listenFailed) LOG.warn("Not receiving invalidations through Postgres; retrying: {}", failure.toString());
                listenFailed = true;
            } finally {
                listening = false;
                if (connection != null) discard(connection);
            }
            try {
                if (!closed.get()) Thread.sleep(RETRY_DELAY_MILLIS);
            } catch (InterruptedException closing) {
                return;
            }
        }
    }

    private void listen(Connection connection) throws SQLException {
        var postgres = connection.unwrap(PGConnection.class);
        try (var statement = connection.createStatement()) {
            statement.execute("LISTEN \"" + channel + "\"");
            warnAboutPooler(statement, postgres);
        }
        listening = true;
        if (listenFailed) LOG.info("Receiving invalidations through Postgres again");
        listenFailed = false;
        // What was sent before this is gone. The first time, this only moves the catch-up horizon to now.
        reportGap("listening on " + channel);
        synchronized (unsentLock) { unsentLock.notifyAll(); } // Postgres is back: do not wait out the retry delay.

        long lastHeard = System.nanoTime();
        while (!closed.get()) {
            var notifications = postgres.getNotifications(POLL_MILLIS);
            if (notifications != null && notifications.length > 0) {
                for (var notification : notifications) receive(notification.getParameter());
                lastHeard = System.nanoTime();
            } else if (System.nanoTime() - lastHeard > CHECK_AFTER_NANOS) {
                // A connection cut without a goodbye looks just like a quiet channel.
                if (!connection.isValid(QUERY_TIMEOUT_SECONDS)) throw new SQLException("The listening connection was lost");
                lastHeard = System.nanoTime();
            }
        }
    }

    /** A transaction-pooling proxy accepts {@code LISTEN} but never delivers a notification. */
    private void warnAboutPooler(java.sql.Statement statement, PGConnection postgres) throws SQLException {
        if (poolerReported) return;
        try (var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            if (!result.next() || result.getInt(1) == postgres.getBackendPID()) return;
        }
        poolerReported = true;
        LOG.warn("The live bus seems to reach Postgres through a connection pooler. With transaction pooling it never "
            + "receives other nodes' invalidations: set budstikke.postgres.url to connect to Postgres directly");
    }

    void receive(String payload) {
        try {
            var envelope = json.readValue(payload, Envelope.class);
            if (envelope.source() == null || envelope.source().isBlank())
                throw new IllegalArgumentException("Message source must not be blank");
            if (nodeId.equals(envelope.source())) return;
            if (envelope.gap()) {
                reportGap("node " + envelope.source() + " lost invalidations");
                return;
            }
            if (envelope.tags() == null || envelope.tags().isEmpty() || !envelope.tags().stream().allMatch(Tags::isValid))
                throw new IllegalArgumentException("Message tags are invalid");
            local.publish(Set.copyOf(envelope.tags()));
            metrics.delivered();
        } catch (RuntimeException failure) {
            metrics.failure();
            LOG.warn("Dropped a malformed message on Postgres channel {}: {}", channel, failure.getMessage());
        }
    }

    private void reportGap(String reason) {
        if (closed.get()) return;
        metrics.gap();
        LOG.debug("Reporting a live bus gap: {}", reason);
        for (var listener : gapListeners) {
            try {
                listener.run();
            } catch (RuntimeException failure) {
                LOG.warn("Live bus gap listener failed", failure);
            }
        }
    }

    // Connections

    private Connection open() throws SQLException {
        var connection = connections.open();
        try {
            connection.setAutoCommit(true);
            connection.setNetworkTimeout(Runnable::run, (int) TimeUnit.SECONDS.toMillis(QUERY_TIMEOUT_SECONDS));
            return connection;
        } catch (SQLException | RuntimeException failure) {
            discard(connection);
            throw failure;
        }
    }

    /** Ends the connection instead of closing it, so a pool can never hand it out while it still listens. */
    private static void discard(Connection connection) {
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException ignored) {
            // Already broken.
        }
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("Postgres live bus is closed");
    }

    /** {@code gap} asks every other node to treat all of its tags as stale; {@code tags} is then empty. */
    record Envelope(String source, List<String> tags, boolean gap) { }
}
