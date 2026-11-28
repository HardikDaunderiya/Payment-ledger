package com.hardik.payledger.idempotency;

public enum IdempotencyState {
    /** Claimed by a request that has not finished yet. */
    IN_PROGRESS,
    /** Finished; the stored response is replayed for repeats. */
    DONE
}
