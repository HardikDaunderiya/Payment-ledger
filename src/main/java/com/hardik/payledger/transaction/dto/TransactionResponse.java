package com.hardik.payledger.transaction.dto;

import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

public record TransactionResponse(
        UUID id,
        TransactionType type,
        TransactionStatus status,
        @Schema(description = "For a payment (AUTHORIZE): the user. For other types: the account debited.")
        UUID payerAccountId,
        @Schema(description = "For a payment (AUTHORIZE): the merchant. For other types: the account credited.")
        UUID payeeAccountId,
        long amountMinor,
        String currency,
        @Schema(description = "The payment this capture/refund/reverse belongs to")
        UUID parentTransactionId,
        @Schema(description = "Epoch seconds, UTC")
        long createdAt,
        @Schema(description = "Epoch seconds, UTC")
        long updatedAt
) {

    public static TransactionResponse from(TransactionRecord txn) {
        return new TransactionResponse(txn.getId(), txn.getType(), txn.getStatus(), txn.getPayerAccountId(),
                txn.getPayeeAccountId(), txn.getAmountMinor(), txn.getCurrency(), txn.getParentTransactionId(),
                txn.getCreatedAt(), txn.getUpdatedAt());
    }
}
