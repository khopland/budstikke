package io.github.khopland.budstikke.mvc;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/** A resource-free transaction manager that supports suspension, for testing synchronization. */
final class FakeTransactionManager extends AbstractPlatformTransactionManager {
    private static final ThreadLocal<Tx> CURRENT = new ThreadLocal<>();

    boolean failCommit;

    private static final class Tx { boolean active; }

    @Override protected Object doGetTransaction() {
        var tx = CURRENT.get();
        if (tx == null) { tx = new Tx(); CURRENT.set(tx); }
        return tx;
    }
    @Override protected boolean isExistingTransaction(Object transaction) { return ((Tx) transaction).active; }
    @Override protected void doBegin(Object transaction, TransactionDefinition definition) { ((Tx) transaction).active = true; }
    @Override protected Object doSuspend(Object transaction) { CURRENT.set(new Tx()); return transaction; }
    @Override protected void doResume(Object transaction, Object suspended) { CURRENT.set((Tx) suspended); }
    @Override protected void doCommit(DefaultTransactionStatus status) {
        if (failCommit) throw new org.springframework.transaction.TransactionSystemException("connection lost during commit");
    }
    @Override protected void doRollback(DefaultTransactionStatus status) {}
    @Override protected void doCleanupAfterCompletion(Object transaction) { ((Tx) transaction).active = false; }
}
