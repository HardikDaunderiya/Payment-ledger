package com.hardik.payledger.idempotency;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Test double with the same claim/complete/release semantics as the Postgres-backed store. */
class InMemoryIdempotencyStore implements IdempotencyStore {

    private final ConcurrentMap<String, IdempotencyKey> rows = new ConcurrentHashMap<>();

    @Override
    public boolean tryClaim(String key, String requestHash) {
        return rows.putIfAbsent(key, IdempotencyKey.inProgress(key, requestHash)) == null;
    }

    @Override
    public Optional<IdempotencyKey> find(String key) {
        return Optional.ofNullable(rows.get(key));
    }

    @Override
    public void complete(String key, int responseStatus, String responseBody, UUID transactionId) {
        rows.get(key).complete(responseStatus, responseBody, transactionId);
    }

    @Override
    public void release(String key) {
        rows.remove(key);
    }
}
