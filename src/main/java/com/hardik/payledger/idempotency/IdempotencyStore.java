package com.hardik.payledger.idempotency;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistence for Idempotency-Keys. Callers own the transaction boundaries:
 * {@link #complete} is meant to run inside the same transaction as the money
 * movement it records.
 */
public interface IdempotencyStore {

    /**
     * Atomically records {@code key} as IN_PROGRESS.
     *
     * @return {@code true} if this caller now owns the key, {@code false} if it already existed
     */
    boolean tryClaim(String key, String requestHash);

    Optional<IdempotencyKey> find(String key);

    /** Marks a claimed key DONE with the response to replay for repeats. */
    void complete(String key, int responseStatus, String responseBody, UUID transactionId);

    /** Deletes a claimed key so the client can retry with it. */
    void release(String key);
}
