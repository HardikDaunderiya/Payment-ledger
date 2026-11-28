package com.hardik.payledger.common;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Defers a side effect (a metric, a log line) until the current transaction
 * commits, so attempts that roll back or get retried don't count.
 */
public final class AfterCommit {

    private AfterCommit() {
    }

    /** Runs {@code action} after commit, or right away when there is no transaction (unit tests). */
    public static void run(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
