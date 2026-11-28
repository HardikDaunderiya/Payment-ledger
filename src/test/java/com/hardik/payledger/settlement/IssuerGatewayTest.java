package com.hardik.payledger.settlement;

import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IssuerGatewayTest {

    private static final TransactionEvent EVENT = new TransactionEvent(UUID.randomUUID(), UUID.randomUUID(),
            TransactionType.CAPTURE, TransactionStatus.CAPTURED, 1_000, "INR", 0);

    /** Issuer that fails its first {@code failures} calls, then succeeds. */
    private static final class ScriptedIssuer implements IssuerClient {
        final AtomicInteger calls = new AtomicInteger();
        private final int failures;

        ScriptedIssuer(int failures) {
            this.failures = failures;
        }

        @Override
        public void settle(TransactionEvent event) {
            if (calls.incrementAndGet() <= failures) {
                throw new IssuerUnavailableException("scripted failure");
            }
        }
    }

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    /** Same shape as application.yml, scaled down: 3 attempts; breaker opens at 50% over 4+ calls. */
    private IssuerGateway gateway(IssuerClient issuer) {
        CircuitBreakerRegistry breakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMinutes(1))
                .recordExceptions(IssuerUnavailableException.class)
                .build());
        RetryRegistry retries = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(3)
                .waitDuration(Duration.ofMillis(1))
                .retryExceptions(IssuerUnavailableException.class)
                .build());
        return new IssuerGateway(issuer, breakers, retries, meters);
    }

    @Test
    void healthyIssuerSettlesOnTheFirstCall() {
        ScriptedIssuer issuer = new ScriptedIssuer(0);

        assertThat(gateway(issuer).settle(EVENT)).isEqualTo(SettlementOutcome.SETTLED);
        assertThat(issuer.calls).hasValue(1);
        assertThat(meters.timer("payledger.issuer.settle", "outcome", "success").count()).isEqualTo(1);
    }

    @Test
    void aTransientFailureIsRetriedInProcess() {
        ScriptedIssuer issuer = new ScriptedIssuer(2);

        assertThat(gateway(issuer).settle(EVENT)).isEqualTo(SettlementOutcome.SETTLED);
        assertThat(issuer.calls).hasValue(3);
        assertThat(meters.timer("payledger.issuer.settle", "outcome", "failure").count()).isEqualTo(2);
    }

    @Test
    void aFailureThatOutlastsTheRetriesIsThrownSoKafkaCanRedeliver() {
        ScriptedIssuer issuer = new ScriptedIssuer(Integer.MAX_VALUE);

        assertThatThrownBy(() -> gateway(issuer).settle(EVENT)).isInstanceOf(IssuerUnavailableException.class);
        assertThat(issuer.calls).hasValue(3);
    }

    @Test
    void resetClosesAnOpenBreakerSoTheIssuerIsCalledAgain() {
        ScriptedIssuer issuer = new ScriptedIssuer(4);
        IssuerGateway gateway = gateway(issuer);
        assertThatThrownBy(() -> gateway.settle(EVENT)).isInstanceOf(IssuerUnavailableException.class);
        gateway.settle(EVENT); // opens the breaker
        assertThat(gateway.breakerState()).isEqualTo(CircuitBreaker.State.OPEN);

        gateway.resetBreaker();

        assertThat(gateway.breakerState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(gateway.settle(EVENT)).isEqualTo(SettlementOutcome.SETTLED);
        assertThat(issuer.calls).hasValue(5);
    }

    @Test
    void sustainedFailuresOpenTheBreakerAndLaterSettlementsAreDeferredWithoutCallingTheIssuer() {
        ScriptedIssuer issuer = new ScriptedIssuer(Integer.MAX_VALUE);
        IssuerGateway gateway = gateway(issuer);

        assertThatThrownBy(() -> gateway.settle(EVENT)).isInstanceOf(IssuerUnavailableException.class); // calls 1-3
        // Call 4 fails and fills the window at 100% failures: the breaker opens, attempt 5 is refused.
        assertThat(gateway.settle(EVENT)).isEqualTo(SettlementOutcome.DEFERRED);
        assertThat(gateway.breakerState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThat(gateway.settle(EVENT)).isEqualTo(SettlementOutcome.DEFERRED);
        assertThat(issuer.calls).hasValue(4);
    }
}
