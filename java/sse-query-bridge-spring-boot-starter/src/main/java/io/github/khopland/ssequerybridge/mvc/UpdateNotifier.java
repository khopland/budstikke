package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.InvalidationPublisher;
import java.time.Clock;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Application-facing convenience API for publishing topic invalidations. */
public final class UpdateNotifier {
    private final InvalidationPublisher publisher;
    private final Clock clock;
    private final BridgeMetrics metrics;

    public UpdateNotifier(InvalidationPublisher publisher, Clock clock) {
        this(publisher, clock, BridgeMetrics.NONE);
    }

    UpdateNotifier(InvalidationPublisher publisher, Clock clock, BridgeMetrics metrics) {
        this.publisher = publisher;
        this.clock = clock;
        this.metrics = metrics;
    }

    public InvalidationEvent invalidate(String topic) {
        var event = new InvalidationEvent(InvalidationEvent.VERSION, UUID.randomUUID().toString(), topic, clock.instant());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publish(event); }
            });
        } else publish(event);
        return event;
    }

    private void publish(InvalidationEvent event) { publisher.publish(event); metrics.published(); }
}
