package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;

class UpdateNotifierTest {
    private final ArrayList<InvalidationEvent> published = new ArrayList<>();
    private final UpdateNotifier notifier = new UpdateNotifier(published::add, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    @AfterEach void cleanupSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test void publishesImmediatelyOutsideATransaction() {
        assertThat(notifier.invalidate("orders")).satisfies(event -> {
            assertThat(event.version()).isEqualTo(1);
            assertThat(event.occurredAt()).isEqualTo(Instant.EPOCH);
        });
        assertThat(published).hasSize(1);
    }

    @Test void publishesOnlyAfterCommit() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        notifier.invalidate("orders");
        assertThat(published).isEmpty();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertThat(published).hasSize(1);
    }
}
