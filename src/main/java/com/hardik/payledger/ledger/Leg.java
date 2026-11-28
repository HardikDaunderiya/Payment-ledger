package com.hardik.payledger.ledger;

import java.util.UUID;

/**
 * One side of a posting, before it is persisted.
 *
 * @param amountMinor always positive; {@link Direction} carries the sign
 */
public record Leg(UUID accountId, Direction direction, long amountMinor) {

    public Leg {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("Leg amount must be positive, got: " + amountMinor);
        }
    }

    public static Leg debit(UUID accountId, long amountMinor) {
        return new Leg(accountId, Direction.DEBIT, amountMinor);
    }

    public static Leg credit(UUID accountId, long amountMinor) {
        return new Leg(accountId, Direction.CREDIT, amountMinor);
    }

    /**
     * Signed effect on the account balance. A DEBIT reduces the account it is
     * applied to and a CREDIT increases it, so a balanced posting moves the same
     * amount out of one account and into another, leaving the system sum at zero.
     */
    public long signedAmount() {
        return direction == Direction.DEBIT ? -amountMinor : amountMinor;
    }
}
