package com.hardik.payledger.transaction;

import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The lifecycle of a payment (the AUTHORIZE transaction's status). */
class PaymentStateMachineTest {

    @ParameterizedTest(name = "{0} -> {1} is allowed")
    @CsvSource({
            "AUTHORIZED, CAPTURED",
            "AUTHORIZED, REVERSED",
            "CAPTURED, REFUNDED",
            "CAPTURED, SETTLED",
            "CAPTURED, PENDING_SETTLEMENT",
            "PENDING_SETTLEMENT, SETTLED",
            "PENDING_SETTLEMENT, REFUNDED",
            "SETTLED, REFUNDED",
    })
    void legalTransitions(TransactionStatus from, TransactionStatus to) {
        assertThat(from.canTransitionTo(to)).isTrue();
    }

    @ParameterizedTest(name = "{0} -> {1} is rejected")
    @CsvSource({
            "AUTHORIZED, REFUNDED",      // can't refund what was never captured
            "AUTHORIZED, SETTLED",
            "CAPTURED, REVERSED",        // after capture, undo is a refund, not a reversal
            "CAPTURED, CAPTURED",        // double capture
            "REVERSED, CAPTURED",        // capture after void
            "REVERSED, REFUNDED",
            "REFUNDED, REFUNDED",        // double refund
            "REFUNDED, SETTLED",
            "SETTLED, CAPTURED",
    })
    void illegalTransitions(TransactionStatus from, TransactionStatus to) {
        assertThat(from.canTransitionTo(to)).isFalse();
    }

    @Test
    void transitionToAppliesALegalMove() {
        TransactionRecord payment = payment(TransactionStatus.AUTHORIZED);

        payment.transitionTo(TransactionStatus.CAPTURED);

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.CAPTURED);
    }

    @Test
    void transitionToRejectsAnIllegalMoveAndKeepsTheOldStatus() {
        TransactionRecord payment = payment(TransactionStatus.REVERSED);

        assertThatThrownBy(() -> payment.transitionTo(TransactionStatus.CAPTURED))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode()).isEqualTo(ErrorCode.INVALID_STATE));
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.REVERSED);
    }

    private static TransactionRecord payment(TransactionStatus status) {
        return TransactionRecord.create(TransactionType.AUTHORIZE, status,
                UUID.randomUUID(), UUID.randomUUID(), 1_000, "INR", null, null);
    }
}
