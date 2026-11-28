package com.hardik.payledger.settlement;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record IssuerStubSettingsRequest(
        @Schema(description = "Simulated issuer latency per call", example = "50")
        @NotNull(message = "latencyMs is required")
        @Min(value = 0, message = "latencyMs must be at least 0")
        @Max(value = 10_000, message = "latencyMs must be at most 10000")
        Long latencyMs,

        @Schema(description = "0.0 = never fails, 1.0 = always fails", example = "1.0")
        @NotNull(message = "failureRate is required")
        @DecimalMin(value = "0.0", message = "failureRate must be at least 0.0")
        @DecimalMax(value = "1.0", message = "failureRate must be at most 1.0")
        Double failureRate
) {
}
