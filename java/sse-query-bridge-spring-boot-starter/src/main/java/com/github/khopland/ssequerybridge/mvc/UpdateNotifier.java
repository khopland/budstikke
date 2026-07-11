package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.UpdateEvent;
import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Application-facing convenience API for publishing query invalidations. */
public final class UpdateNotifier {
    private final UpdateEventPublisher publisher;
    private final Clock clock;

    public UpdateNotifier(UpdateEventPublisher publisher, Clock clock) {
        this.publisher = publisher;
        this.clock = clock;
    }

    public UpdateEvent invalidate(String topic, QueryKey... queryKeys) {
        return invalidate(topic, Arrays.asList(queryKeys));
    }

    public UpdateEvent invalidate(String topic, List<QueryKey> queryKeys) {
        var event = new UpdateEvent(UUID.randomUUID().toString(), topic, queryKeys, clock.instant());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publisher.publish(event); }
            });
        } else {
            publisher.publish(event);
        }
        return event;
    }
}
