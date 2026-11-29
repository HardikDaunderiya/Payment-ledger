package com.hardik.payledger.payment.dto;

import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.ledger.Direction;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** A payment plus every money movement it caused, each with its double-entry legs. */
public record PaymentDetailResponse(
        PaymentResponse payment,
        @Schema(description = "The AUTHORIZE posting first, then capture/reverse/refund postings in the order they happened")
        List<Step> steps
) {

    public record Step(
            UUID transactionId,
            TransactionType type,
            TransactionStatus status,
            long amountMinor,
            @Schema(description = "Epoch seconds, UTC")
            long createdAt,
            @Schema(description = "Debits first. Debits and credits always sum to the same amount.")
            List<LegView> legs
    ) {
    }

    public record LegView(
            UUID accountId,
            AccountKind accountKind,
            String ownerRef,
            Direction direction,
            long amountMinor
    ) {
    }
}
