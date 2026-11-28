package com.hardik.payledger.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * One leg of a balanced posting. Entries are append-only: a correction is a new
 * transaction, never an edit or delete of an existing entry.
 */
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    private UUID id;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Direction direction;

    /** Always positive; {@link #direction} carries the sign. */
    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    /** Epoch seconds (UTC), not {@link Instant} — this schema stores all timestamps as BIGINT. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt = Instant.now().getEpochSecond();

    protected LedgerEntry() {
        // for JPA
    }

    private LedgerEntry(UUID transactionId, UUID accountId, Direction direction, long amountMinor) {
        this.id = UUID.randomUUID();
        this.transactionId = transactionId;
        this.accountId = accountId;
        this.direction = direction;
        this.amountMinor = amountMinor;
    }

    public static LedgerEntry create(UUID transactionId, UUID accountId, Direction direction, long amountMinor) {
        return new LedgerEntry(transactionId, accountId, direction, amountMinor);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public Direction getDirection() {
        return direction;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public long getCreatedAt() {
        return createdAt;
    }
}
