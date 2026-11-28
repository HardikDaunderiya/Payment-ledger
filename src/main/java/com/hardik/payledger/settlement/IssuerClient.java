package com.hardik.payledger.settlement;

import com.hardik.payledger.transaction.TransactionEvent;

/**
 * The card issuer / bank that settles captured funds. Only a stub exists
 * ({@link StubIssuerClient}); a real client would be another implementation.
 * Implementations must be idempotent per {@code transactionId}, because a
 * redelivered event can settle the same payment twice.
 */
public interface IssuerClient {

    /** @throws IssuerUnavailableException on a transient failure */
    void settle(TransactionEvent event);
}
