package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.UpdateEvent;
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
    private final ArrayList<UpdateEvent> published = new ArrayList<>();
    private final UpdateNotifier notifier = new UpdateNotifier(published::add,
        Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    @AfterEach void cleanupSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test void publishesImmediatelyOutsideATransaction() {
        notifier.invalidate("orders", QueryKey.of("orders"));
        assertThat(published).hasSize(1);
    }

    @Test void publishesAfterCommit() {
        beginTransactionSynchronization();
        notifier.invalidate("orders", QueryKey.of("orders"));
        assertThat(published).isEmpty();
        TransactionSynchronizationManager.getSynchronizations()
            .forEach(TransactionSynchronization::afterCommit);
        assertThat(published).hasSize(1);
    }

    @Test void doesNotPublishAfterRollback() {
        beginTransactionSynchronization();
        notifier.invalidate("orders", QueryKey.of("orders"));
        TransactionSynchronizationManager.getSynchronizations()
            .forEach(synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        assertThat(published).isEmpty();
    }

    private static void beginTransactionSynchronization() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
    }
}
