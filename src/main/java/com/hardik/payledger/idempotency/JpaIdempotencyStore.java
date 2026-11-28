package com.hardik.payledger.idempotency;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Component
class JpaIdempotencyStore implements IdempotencyStore {

    private final IdempotencyKeyRepository repository;

    JpaIdempotencyStore(IdempotencyKeyRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean tryClaim(String key, String requestHash) {
        return repository.insertIfAbsent(key, requestHash, Instant.now().getEpochSecond()) == 1;
    }

    @Override
    public Optional<IdempotencyKey> find(String key) {
        return repository.findById(key);
    }

    @Override
    public void complete(String key, int responseStatus, String responseBody, UUID transactionId) {
        IdempotencyKey row = repository.findById(key)
                .orElseThrow(() -> new IllegalStateException("Claimed idempotency key is missing: " + key));
        // Managed entity: the update is flushed when the surrounding transaction commits.
        row.complete(responseStatus, responseBody, transactionId);
    }

    @Override
    public void release(String key) {
        repository.deleteById(key);
    }
}
