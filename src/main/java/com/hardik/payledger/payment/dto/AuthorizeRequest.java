package com.hardik.payledger.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

public record AuthorizeRequest(
        @Schema(description = "The user's USER_AVAILABLE account")
        @NotNull(message = "payerAccountId is required")
        UUID payerAccountId,

        @Schema(description = "A MERCHANT account")
        @NotNull(message = "payeeAccountId is required")
        UUID payeeAccountId,

        @Schema(description = "Minor units (paise/cents)", example = "2500")
        @NotNull(message = "amountMinor is required")
        @Positive(message = "amountMinor must be positive")
        Long amountMinor,

        @Schema(example = "INR")
        @NotNull(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter ISO-4217 code")
        String currency
) {
}
