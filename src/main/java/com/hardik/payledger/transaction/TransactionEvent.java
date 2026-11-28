package com.hardik.payledger.transaction;

import java.time.Instant;
import java.util.UUID;

/**
 * Published to {@code payledger.transactions} when a payment is captured; the
 * settlement consumer settles it with the issuer.
 *
 * @param eventId       unique per event, for tracing and spotting redeliveries
 * @param transactionId the payment (its AUTHORIZE transaction)
 * @param amountMinor   the captured amount
 * @param occurredAt    epoch seconds, UTC
 */
public record TransactionEvent(
        UUID eventId,
        UUID transactionId,
        TransactionType type,
        TransactionStatus status,
        long amountMinor,
        String currency,
        long occurredAt
) {

    public static TransactionEvent captured(TransactionRecord payment, long capturedMinor) {
        return new TransactionEvent(UUID.randomUUID(), payment.getId(), TransactionType.CAPTURE,
                TransactionStatus.CAPTURED, capturedMinor, payment.getCurrency(), Instant.now().getEpochSecond());
    }
}
