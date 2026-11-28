package com.hardik.payledger.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

public record CaptureRequest(
        @Schema(description = "Amount to capture in minor units. Omit to capture the full authorized amount; "
                + "a smaller amount releases the rest of the hold back to the user.", example = "2500")
        @Positive(message = "amountMinor must be positive")
        Long amountMinor
) {
}
