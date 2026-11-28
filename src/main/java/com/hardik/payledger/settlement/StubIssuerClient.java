package com.hardik.payledger.settlement;

import com.hardik.payledger.transaction.TransactionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Fake issuer with configurable latency and failure rate, to exercise retries,
 * the dead-letter topic and the circuit breaker. Settable at runtime through
 * {@code PUT /api/v1/demo/issuer}.
 */
@Component
public class StubIssuerClient implements IssuerClient {

    private static final Logger log = LoggerFactory.getLogger(StubIssuerClient.class);

    private final DoubleSupplier random;
    private volatile long latencyMs;
    private volatile double failureRate;

    @Autowired
    public StubIssuerClient(@Value("${payledger.issuer.latency-ms:50}") long latencyMs,
                            @Value("${payledger.issuer.failure-rate:0.0}") double failureRate) {
        this(latencyMs, failureRate, () -> ThreadLocalRandom.current().nextDouble());
    }

    StubIssuerClient(long latencyMs, double failureRate, DoubleSupplier random) {
        this.random = random;
        configure(latencyMs, failureRate);
    }

    @Override
    public void settle(TransactionEvent event) {
        sleep(latencyMs);
        if (random.getAsDouble() < failureRate) {
            throw new IssuerUnavailableException("Stub issuer could not settle " + event.transactionId());
        }
        log.debug("Stub issuer settled {} for {} {}", event.transactionId(), event.amountMinor(), event.currency());
    }

    /**
     * @param latencyMs   0 to 10,000
     * @param failureRate 0.0 (never fails) to 1.0 (always fails)
     */
    public void configure(long latencyMs, double failureRate) {
        if (latencyMs < 0 || latencyMs > 10_000) {
            throw new IllegalArgumentException("latencyMs must be between 0 and 10000, got: " + latencyMs);
        }
        if (failureRate < 0.0 || failureRate > 1.0) {
            throw new IllegalArgumentException("failureRate must be between 0.0 and 1.0, got: " + failureRate);
        }
        this.latencyMs = latencyMs;
        this.failureRate = failureRate;
    }

    public long latencyMs() {
        return latencyMs;
    }

    public double failureRate() {
        return failureRate;
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IssuerUnavailableException("Interrupted while calling the issuer");
        }
    }
}
