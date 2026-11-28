package com.hardik.payledger.settlement;

/** Transient issuer failure: worth retrying, and counted by the circuit breaker. */
public class IssuerUnavailableException extends RuntimeException {

    public IssuerUnavailableException(String message) {
        super(message);
    }
}
