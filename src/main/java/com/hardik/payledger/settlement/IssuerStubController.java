package com.hardik.payledger.settlement;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Demo controls", description = "Test/demo knobs for the stubbed issuer. Not part of the payments API.")
@RestController
@RequestMapping("/api/v1/demo/issuer")
public class IssuerStubController {

    private final StubIssuerClient issuer;
    private final IssuerGateway gateway;

    public IssuerStubController(StubIssuerClient issuer, IssuerGateway gateway) {
        this.issuer = issuer;
        this.gateway = gateway;
    }

    @Operation(summary = "Show the stub issuer's settings and the circuit breaker state")
    @GetMapping
    public IssuerStubSettings get() {
        return current();
    }

    @Operation(summary = "Change the stub issuer's latency and failure rate",
            description = "Set failureRate to 1.0 to watch retries, the dead-letter topic and the circuit breaker; "
                    + "set it back to 0.0 to recover.")
    @PutMapping
    public IssuerStubSettings configure(@Valid @RequestBody IssuerStubSettingsRequest request) {
        issuer.configure(request.latencyMs(), request.failureRate());
        return current();
    }

    @Operation(summary = "Reset the issuer circuit breaker",
            description = "Closes the breaker and clears its call history, so a demo starts from a known state.")
    @PostMapping("/breaker/reset")
    public IssuerStubSettings resetBreaker() {
        gateway.resetBreaker();
        return current();
    }

    private IssuerStubSettings current() {
        return new IssuerStubSettings(issuer.latencyMs(), issuer.failureRate(), gateway.breakerState());
    }
}
