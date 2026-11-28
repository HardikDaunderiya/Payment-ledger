package com.hardik.payledger.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private UUID id;

    @Column(name = "owner_ref")
    private String ownerRef;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountKind kind;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    /**
     * Optimistic lock. Two concurrent spends against the same account cannot both
     * commit: the loser sees a stale version and Hibernate throws, which the
     * service layer retries. This is what prevents lost updates / double-spend.
     */
    @Version
    @Column(nullable = false)
    private long version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountStatus status = AccountStatus.ACTIVE;

    /** Epoch seconds (UTC), not {@link Instant} — this schema stores all timestamps as BIGINT. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt = Instant.now().getEpochSecond();

    @Column(name = "updated_at", nullable = false)
    private long updatedAt = Instant.now().getEpochSecond();

    protected Account() {
        // for JPA
    }

    private Account(UUID id, String ownerRef, AccountKind kind, String currency) {
        this.id = id;
        this.ownerRef = ownerRef;
        this.kind = kind;
        this.currency = currency;
    }

    public static Account create(String ownerRef, AccountKind kind, String currency) {
        return new Account(UUID.randomUUID(), ownerRef, kind, currency);
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now().getEpochSecond();
    }

    /** Applies a signed delta. Callers are responsible for the funds check. */
    public void applyDelta(long deltaMinor) {
        this.balanceMinor += deltaMinor;
    }

    public UUID getId() {
        return id;
    }

    public String getOwnerRef() {
        return ownerRef;
    }

    public AccountKind getKind() {
        return kind;
    }

    public String getCurrency() {
        return currency;
    }

    public long getBalanceMinor() {
        return balanceMinor;
    }

    public long getVersion() {
        return version;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }
}
