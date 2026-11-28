package com.hardik.payledger.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Runs a unit of work in its own transaction and re-runs it from scratch when
 * it loses an optimistic-lock race ({@code @Version} conflict at commit).
 *
 * <p>Each attempt is a fresh transaction with a fresh persistence context, so a
 * retry re-reads current balances and statuses and re-checks every rule against
 * them. That is what turns "two requests both saw 1000 available" into
 * "the second one now sees 0 and fails with INSUFFICIENT_FUNDS".
 *
 * <p>Must be the outermost transaction boundary: inside an existing transaction
 * the conflict would only surface at the outer commit, after this loop returned.
 */
@Component
public class OptimisticRetry {

    private static final Logger log = LoggerFactory.getLogger(OptimisticRetry.class);

    private final TransactionTemplate transactionTemplate;
    private final int maxAttempts;
    private final long backoffMillis;

    @Autowired
    public OptimisticRetry(PlatformTransactionManager transactionManager,
                           @Value("${payledger.retry.max-attempts:5}") int maxAttempts,
                           @Value("${payledger.retry.backoff-millis:20}") long backoffMillis) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1, got: " + maxAttempts);
        }
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.maxAttempts = maxAttempts;
        this.backoffMillis = backoffMillis;
    }

    /**
     * @throws PayLedgerException {@code CONCURRENT_MODIFICATION} if every attempt hit a version conflict
     * @throws IllegalStateException if called inside an existing transaction
     */
    public <T> T run(Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "OptimisticRetry must own the transaction; it was called inside an existing one");
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return transactionTemplate.execute(status -> work.get());
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= maxAttempts) {
                    log.warn("Giving up after {} attempts: {}", attempt, e.getMessage());
                    throw new PayLedgerException(ErrorCode.CONCURRENT_MODIFICATION,
                            "Too many concurrent updates to the same account or payment; retry the request");
                }
                log.debug("Version conflict on attempt {}/{}, retrying: {}", attempt, maxAttempts, e.getMessage());
                backoff(attempt);
            }
        }
    }

    /** Linear backoff with jitter, so racing requests don't collide again in lockstep. */
    private void backoff(int attempt) {
        if (backoffMillis <= 0) {
            return;
        }
        long sleep = backoffMillis * attempt + ThreadLocalRandom.current().nextLong(backoffMillis);
        try {
            Thread.sleep(sleep);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PayLedgerException(ErrorCode.CONCURRENT_MODIFICATION, "Interrupted while retrying");
        }
    }
}
