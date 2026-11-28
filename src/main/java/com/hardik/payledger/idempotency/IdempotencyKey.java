package com.hardik.payledger.idempotency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "idempotency_keys")
public class IdempotencyKey {

    @Id
    @Column(name = "key", length = 128)
    private String key;

    /** SHA-256 of the operation and request, so a reused key with a different request is detected. */
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private IdempotencyState state;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(name = "response_body", columnDefinition = "text")
    private String responseBody;

    @Column(name = "transaction_id")
    private UUID transactionId;

    /** Epoch seconds (UTC), like every timestamp in this schema. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt;

    protected IdempotencyKey() {
        // for JPA
    }

    private IdempotencyKey(String key, String requestHash) {
        this.key = key;
        this.requestHash = requestHash;
        this.state = IdempotencyState.IN_PROGRESS;
        this.createdAt = Instant.now().getEpochSecond();
    }

    public static IdempotencyKey inProgress(String key, String requestHash) {
        return new IdempotencyKey(key, requestHash);
    }

    public void complete(int responseStatus, String responseBody, UUID transactionId) {
        this.state = IdempotencyState.DONE;
        this.responseStatus = responseStatus;
        this.responseBody = responseBody;
        this.transactionId = transactionId;
    }

    public String getKey() {
        return key;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public IdempotencyState getState() {
        return state;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public long getCreatedAt() {
        return createdAt;
    }
}
