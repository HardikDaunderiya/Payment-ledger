package com.hardik.payledger.transaction;

/**
 * Status of a transaction. For a payment (an AUTHORIZE transaction) this is
 * the payment's lifecycle, and only the transitions in {@link #canTransitionTo}
 * are legal:
 *
 * <pre>
 * AUTHORIZED ─┬─► CAPTURED ─┬─► SETTLED ────────────► REFUNDED
 *             │             ├─► PENDING_SETTLEMENT ─► SETTLED / REFUNDED
 *             │             └─► REFUNDED
 *             └─► REVERSED
 * </pre>
 *
 * Child transactions (CAPTURE, REFUND, REVERSE, FUND) are written once with
 * their final status and do not transition.
 */
public enum TransactionStatus {
    AUTHORIZED,
    CAPTURED,
    REVERSED,
    REFUNDED,
    SETTLED,
    PENDING_SETTLEMENT,
    /** Reserved for settlement failures; nothing moves a payment here yet. */
    FAILED;

    public boolean canTransitionTo(TransactionStatus next) {
        return switch (this) {
            case AUTHORIZED -> next == CAPTURED || next == REVERSED;
            case CAPTURED -> next == REFUNDED || next == SETTLED || next == PENDING_SETTLEMENT;
            case PENDING_SETTLEMENT -> next == SETTLED || next == REFUNDED;
            case SETTLED -> next == REFUNDED;
            case REVERSED, REFUNDED, FAILED -> false;
        };
    }
}
