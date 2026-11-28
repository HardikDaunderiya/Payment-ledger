package com.hardik.payledger.common;

/**
 * Minor-unit arithmetic helpers. Money is always a {@code long} count of minor
 * units (paise/cents) — never {@code float}/{@code double}, which cannot
 * represent currency amounts exactly.
 */
public final class Money {

    private Money() {
    }

    /** Throws if {@code amountMinor} is not strictly positive. */
    public static void requirePositive(long amountMinor, String fieldName) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive, got: " + amountMinor);
        }
    }

    /** Throws {@link PayLedgerException} (CURRENCY_MISMATCH) if the two currencies differ. */
    public static void requireSameCurrency(String a, String b) {
        if (!a.equals(b)) {
            throw new PayLedgerException(ErrorCode.CURRENCY_MISMATCH,
                    "Currency mismatch: %s vs %s".formatted(a, b));
        }
    }
}
