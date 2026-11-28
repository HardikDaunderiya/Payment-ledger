package com.hardik.payledger.payment;

import com.hardik.payledger.common.AfterCommit;
import com.hardik.payledger.transaction.TransactionStatus;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * {@code payledger.payments{status=authorized|captured|refunded|reversed}}, exported
 * as {@code payledger_payments_total}. Counted after commit, so idempotent replays
 * and retried attempts never inflate it.
 */
@Component
public class PaymentMetrics {

    private final MeterRegistry registry;

    public PaymentMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void countAfterCommit(TransactionStatus status) {
        AfterCommit.run(() -> registry.counter("payledger.payments",
                "status", status.name().toLowerCase(Locale.ROOT)).increment());
    }
}
