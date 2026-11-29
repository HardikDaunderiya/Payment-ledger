package com.hardik.payledger.transaction;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<TransactionRecord, UUID> {

    /** Child postings (capture, refund, reverse) of a payment. */
    List<TransactionRecord> findByParentTransactionId(UUID parentTransactionId);

    List<TransactionRecord> findByParentTransactionIdIn(Collection<UUID> parentTransactionIds);

    /**
     * Newest first. {@code created_at} is in whole seconds, so {@code id} breaks ties:
     * the order is stable across calls, and a polling list doesn't reshuffle.
     */
    List<TransactionRecord> findByTypeOrderByCreatedAtDescIdDesc(TransactionType type, Pageable page);
}
