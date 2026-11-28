package com.hardik.payledger.transaction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;

import java.time.Instant;
import java.util.UUID;

/**
 * Named {@code TransactionRecord} rather than {@code Transaction} to avoid
 * colliding with {@code jakarta.transaction.Transactional} imports and the
 * general noise around "Transaction" in a Spring codebase.
 */
@Entity
@Table(name = "transactions")
public class TransactionRecord {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionStatus status;

    @Column(name = "payer_account_id")
    private UUID payerAccountId;

    @Column(name = "payee_account_id")
    private UUID payeeAccountId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "parent_transaction_id")
    private UUID parentTransactionId;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    /**
     * Optimistic lock on the payment's status. Two concurrent lifecycle calls on
     * the same payment (say capture and reverse) can't both commit: the loser's
     * update hits a stale version, and the retry re-reads the new status.
     */
    @Version
    @Column(nullable = false)
    private long version;

    /** Epoch seconds (UTC), not {@link Instant} — this schema stores all timestamps as BIGINT. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt = Instant.now().getEpochSecond();

    @Column(name = "updated_at", nullable = false)
    private long updatedAt = Instant.now().getEpochSecond();

    protected TransactionRecord() {
        // for JPA
    }

    private TransactionRecord(TransactionType type, TransactionStatus status, UUID payerAccountId,
                              UUID payeeAccountId, long amountMinor, String currency,
                              UUID parentTransactionId, String idempotencyKey) {
        this.id = UUID.randomUUID();
        this.type = type;
        this.status = status;
        this.payerAccountId = payerAccountId;
        this.payeeAccountId = payeeAccountId;
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.parentTransactionId = parentTransactionId;
        this.idempotencyKey = idempotencyKey;
    }

    public static TransactionRecord create(TransactionType type, TransactionStatus status,
                                           UUID payerAccountId, UUID payeeAccountId,
                                           long amountMinor, String currency,
                                           UUID parentTransactionId, String idempotencyKey) {
        return new TransactionRecord(type, status, payerAccountId, payeeAccountId,
                amountMinor, currency, parentTransactionId, idempotencyKey);
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now().getEpochSecond();
    }

    /**
     * Moves to {@code newStatus} if the lifecycle allows it.
     *
     * @throws PayLedgerException {@code INVALID_STATE} if the move is not allowed
     */
    public void transitionTo(TransactionStatus newStatus) {
        if (!status.canTransitionTo(newStatus)) {
            throw new PayLedgerException(ErrorCode.INVALID_STATE,
                    "Transaction %s is %s and cannot move to %s".formatted(id, status, newStatus));
        }
        this.status = newStatus;
    }

    public UUID getId() {
        return id;
    }

    public TransactionType getType() {
        return type;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public UUID getPayerAccountId() {
        return payerAccountId;
    }

    public UUID getPayeeAccountId() {
        return payeeAccountId;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public UUID getParentTransactionId() {
        return parentTransactionId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }
}
