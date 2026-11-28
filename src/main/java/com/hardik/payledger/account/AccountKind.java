package com.hardik.payledger.account;

/**
 * Double-entry needs counterparties, so a "user" is really two accounts:
 * spendable funds ({@code USER_AVAILABLE}) and funds reserved by an
 * authorization ({@code USER_HELD}), grouped by {@code owner_ref}.
 */
public enum AccountKind {
    USER_AVAILABLE,
    USER_HELD,
    MERCHANT,
    /** Money entering or leaving the system; carries the offset that keeps the system sum at zero. */
    EXTERNAL_CLEARING
}
