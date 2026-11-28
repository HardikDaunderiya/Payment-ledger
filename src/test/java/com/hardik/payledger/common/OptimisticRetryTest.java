package com.hardik.payledger.common;

import com.hardik.payledger.account.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class OptimisticRetryTest {

    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final OptimisticRetry retry = new OptimisticRetry(txManager, 3, 0);

    @AfterEach
    void clearTransactionFlag() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void returnsTheResultWhenTheFirstAttemptSucceeds() {
        assertThat(retry.run(() -> "ok")).isEqualTo("ok");
    }

    @Test
    void reRunsTheWorkAfterAVersionConflict() {
        AtomicInteger attempts = new AtomicInteger();

        String result = retry.run(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw versionConflict();
            }
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(attempts).hasValue(3);
    }

    @Test
    void givesUpWithConcurrentModificationAfterMaxAttempts() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> retry.run(() -> {
            attempts.incrementAndGet();
            throw versionConflict();
        }))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode())
                        .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertThat(attempts).hasValue(3);
    }

    @Test
    void doesNotRetryBusinessErrors() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> retry.run(() -> {
            attempts.incrementAndGet();
            throw new PayLedgerException(ErrorCode.INSUFFICIENT_FUNDS, "no money");
        }))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode())
                        .isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
        assertThat(attempts).hasValue(1);
    }

    @Test
    void eachAttemptGetsAFreshTransaction() {
        AtomicInteger attempts = new AtomicInteger();

        retry.run(() -> {
            if (attempts.incrementAndGet() == 1) {
                throw versionConflict();
            }
            return "ok";
        });

        verify(txManager, times(2)).getTransaction(any());
        verify(txManager, times(1)).rollback(any());
        verify(txManager, times(1)).commit(any());
    }

    @Test
    void refusesToRunInsideAnOuterTransaction() {
        // Inside an outer transaction the version conflict only surfaces at the
        // outer commit, after the retry loop has already returned.
        TransactionSynchronizationManager.setActualTransactionActive(true);

        assertThatThrownBy(() -> retry.run(() -> "ok")).isInstanceOf(IllegalStateException.class);
    }

    private static ObjectOptimisticLockingFailureException versionConflict() {
        return new ObjectOptimisticLockingFailureException(Account.class, UUID.randomUUID());
    }
}
