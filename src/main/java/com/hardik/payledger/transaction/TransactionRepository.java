package com.hardik.payledger.transaction;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<TransactionRecord, UUID> {

    /** Child postings (capture, refund, reverse) of a payment. */
    List<TransactionRecord> findByParentTransactionId(UUID parentTransactionId);
}
