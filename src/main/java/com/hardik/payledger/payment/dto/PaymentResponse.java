package com.hardik.payledger.payment.dto;

import com.hardik.payledger.idempotency.IdempotentResult;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/** The current state of a payment, returned by every lifecycle call. */
public record PaymentResponse(
        @Schema(description = "The payment id (its AUTHORIZE transaction). Use it for capture/refund/reverse.")
        UUID transactionId,
        TransactionStatus status,
        UUID payerAccountId,
        UUID payeeAccountId,
        @Schema(description = "Authorized amount, minor units")
        long amountMinor,
        @Schema(description = "Captured so far, minor units")
        long capturedMinor,
        @Schema(description = "Refunded so far, minor units")
        long refundedMinor,
        String currency,
        @Schema(description = "When the payment was authorized, epoch seconds UTC")
        long createdAt
) implements IdempotentResult {

    public static PaymentResponse of(TransactionRecord payment, long capturedMinor, long refundedMinor) {
        return new PaymentResponse(payment.getId(), payment.getStatus(), payment.getPayerAccountId(),
                payment.getPayeeAccountId(), payment.getAmountMinor(), capturedMinor, refundedMinor,
                payment.getCurrency(), payment.getCreatedAt());
    }
}
