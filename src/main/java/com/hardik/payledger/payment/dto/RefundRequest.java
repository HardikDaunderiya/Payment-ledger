package com.hardik.payledger.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

public record RefundRequest(
        @Schema(description = "Amount to refund in minor units. Omit to refund everything captured.", example = "2500")
        @Positive(message = "amountMinor must be positive")
        Long amountMinor
) {
}
