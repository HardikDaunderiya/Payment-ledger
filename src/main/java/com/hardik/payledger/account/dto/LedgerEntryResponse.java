package com.hardik.payledger.account.dto;

import com.hardik.payledger.ledger.Direction;
import com.hardik.payledger.ledger.LedgerEntry;

import java.util.UUID;

public record LedgerEntryResponse(
        UUID id,
        UUID transactionId,
        UUID accountId,
        Direction direction,
        long amountMinor,
        long createdAt
) {

    public static LedgerEntryResponse from(LedgerEntry entry) {
        return new LedgerEntryResponse(entry.getId(), entry.getTransactionId(), entry.getAccountId(),
                entry.getDirection(), entry.getAmountMinor(), entry.getCreatedAt());
    }
}
