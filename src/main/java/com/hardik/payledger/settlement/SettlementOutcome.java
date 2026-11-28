package com.hardik.payledger.settlement;

public enum SettlementOutcome {
    /** The issuer confirmed settlement. */
    SETTLED,
    /** The circuit breaker is open; the issuer was not called. Settle later. */
    DEFERRED
}
