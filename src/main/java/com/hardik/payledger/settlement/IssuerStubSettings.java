package com.hardik.payledger.settlement;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.swagger.v3.oas.annotations.media.Schema;

public record IssuerStubSettings(
        long latencyMs,
        double failureRate,
        @Schema(description = "Current state of the issuer circuit breaker: CLOSED, OPEN or HALF_OPEN")
        CircuitBreaker.State breakerState
) {
}
