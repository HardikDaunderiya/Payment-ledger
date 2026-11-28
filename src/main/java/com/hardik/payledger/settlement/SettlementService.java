package com.hardik.payledger.settlement;

import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.OptimisticRetry;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import com.hardik.payledger.transaction.TransactionStatus;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Settles a captured payment with the issuer and records the result on the
 * payment: CAPTURED → SETTLED, or CAPTURED → PENDING_SETTLEMENT while the
 * issuer's circuit breaker is open.
 *
 * <p>Safe under redelivery: a payment that is already SETTLED (or REFUNDED) is
 * skipped without calling the issuer. The issuer call happens outside any
 * database transaction, so a slow issuer never holds a connection or row lock.
 *
 * <p>Counts {@code payledger.settlement{result=settled|deferred|skipped|failed}};
 * {@code dlq} is counted where the dead-letter publish happens.
 */
@Service
public class SettlementService {

    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    private final TransactionRepository transactions;
    private final IssuerGateway issuer;
    private final OptimisticRetry retry;
    private final TransactionTemplate readOnly;
    private final MeterRegistry meters;

    public SettlementService(TransactionRepository transactions,
                             IssuerGateway issuer,
                             OptimisticRetry retry,
                             PlatformTransactionManager transactionManager,
                             MeterRegistry meters) {
        this.transactions = transactions;
        this.issuer = issuer;
        this.retry = retry;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.meters = meters;
    }

    /**
     * @throws IssuerUnavailableException if the issuer kept failing; Kafka redelivers, then dead-letters
     * @throws PayLedgerException         {@code TRANSACTION_NOT_FOUND} for an unknown payment (dead-lettered at once)
     */
    public void settle(TransactionEvent event) {
        UUID paymentId = event.transactionId();
        TransactionStatus current = readOnly.execute(status -> payment(paymentId).getStatus());
        if (!awaitingSettlement(current)) {
            log.info("Skipping settlement of {}: already {}", paymentId, current);
            count("skipped");
            return;
        }

        SettlementOutcome outcome;
        try {
            outcome = issuer.settle(event);
        } catch (IssuerUnavailableException e) {
            log.warn("Issuer failed to settle {}; Kafka will redeliver: {}", paymentId, e.getMessage());
            count("failed");
            throw e;
        }

        TransactionStatus target = outcome == SettlementOutcome.SETTLED
                ? TransactionStatus.SETTLED
                : TransactionStatus.PENDING_SETTLEMENT;
        boolean recorded = retry.run(() -> record(paymentId, target));
        if (!recorded) {
            count("skipped");
            return;
        }
        log.info("Payment {} is {}", paymentId, target);
        count(outcome == SettlementOutcome.SETTLED ? "settled" : "deferred");
    }

    /** @return {@code false} if the payment left the settleable states while the issuer was being called */
    private boolean record(UUID paymentId, TransactionStatus target) {
        TransactionRecord payment = payment(paymentId);
        if (!awaitingSettlement(payment.getStatus())) {
            log.warn("Payment {} became {} while settling; leaving it as is", paymentId, payment.getStatus());
            return false;
        }
        if (payment.getStatus() != target) {
            payment.transitionTo(target);
        }
        return true;
    }

    private static boolean awaitingSettlement(TransactionStatus status) {
        return status == TransactionStatus.CAPTURED || status == TransactionStatus.PENDING_SETTLEMENT;
    }

    private TransactionRecord payment(UUID paymentId) {
        return transactions.findById(paymentId)
                .orElseThrow(() -> new PayLedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Settlement event for unknown payment " + paymentId));
    }

    private void count(String result) {
        meters.counter("payledger.settlement", "result", result).increment();
    }
}
