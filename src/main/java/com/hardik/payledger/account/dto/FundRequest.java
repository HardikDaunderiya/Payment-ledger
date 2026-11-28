package com.hardik.payledger.account.dto;

import jakarta.validation.constraints.Positive;

public record FundRequest(
        @Positive(message = "amountMinor must be positive")
        long amountMinor
) {
}
