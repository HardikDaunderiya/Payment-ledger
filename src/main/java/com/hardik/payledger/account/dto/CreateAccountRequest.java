package com.hardik.payledger.account.dto;

import com.hardik.payledger.account.AccountKind;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateAccountRequest(
        String ownerRef,

        @NotNull(message = "kind is required")
        AccountKind kind,

        @NotNull(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter ISO-4217 code")
        String currency
) {
}
