package com.hardik.payledger.idempotency;

import java.util.UUID;

/** A response that can be stored against an Idempotency-Key, linked to the transaction it produced. */
public interface IdempotentResult {

    UUID transactionId();
}
