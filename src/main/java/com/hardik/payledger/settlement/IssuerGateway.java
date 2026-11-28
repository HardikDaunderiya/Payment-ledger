package com.hardik.payledger.settlement;

import com.hardik.payledger.transaction.TransactionEvent;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * Calls the issuer through Resilience4j: {@code Retry( CircuitBreaker( issuer ) )},
 * both configured under the name {@code issuer} in application.yml.
 *
 * <ul>
 *   <li>Transient failures are retried in-process (Retry), and every attempt is
 *       recorded by the breaker.</li>
 *   <li>If all attempts fail, the exception propagates so Kafka redelivers the
 *       event, and finally dead-letters it.</li>
 *   <li>Once the breaker is open, the issuer is not called at all; the result
 *       is {@link SettlementOutcome#DEFERRED} and the payment waits in
 *       PENDING_SETTLEMENT instead of burning retries against a dead issuer.</li>
 * </ul>
 */
@Component
public class IssuerGateway {

    private static final Logger log = LoggerFactory.getLogger(IssuerGateway.class);
    static final String NAME = "issuer";

    private final IssuerClient issuer;
    private final CircuitBreaker breaker;
    private final Retry retry;
    private final MeterRegistry meters;

    public IssuerGateway(IssuerClient issuer,
                         CircuitBreakerRegistry breakers,
                         RetryRegistry retries,
                         MeterRegistry meters) {
        this.issuer = issuer;
        this.breaker = breakers.circuitBreaker(NAME);
        this.retry = retries.retry(NAME);
        this.meters = meters;
    }

    /** @throws IssuerUnavailableException if every attempt failed and the breaker is still closed */
    public SettlementOutcome settle(TransactionEvent event) {
        Supplier<SettlementOutcome> guarded = Retry.decorateSupplier(retry,
                CircuitBreaker.decorateSupplier(breaker, () -> callIssuer(event)));
        try {
            return guarded.get();
        } catch (CallNotPermittedException open) {
            log.warn("Issuer circuit breaker is {}; deferring settlement of {}", breaker.getState(), event.transactionId());
            return SettlementOutcome.DEFERRED;
        }
    }

    public CircuitBreaker.State breakerState() {
        return breaker.getState();
    }

    /** Demo/test control: closes the breaker and forgets its recorded calls. */
    public void resetBreaker() {
        breaker.reset();
        log.info("Issuer circuit breaker reset to {}", breaker.getState());
    }

    /** One real issuer call, timed as {@code payledger.issuer.settle{outcome=success|failure}}. */
    private SettlementOutcome callIssuer(TransactionEvent event) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "failure";
        try {
            issuer.settle(event);
            outcome = "success";
            return SettlementOutcome.SETTLED;
        } finally {
            sample.stop(meters.timer("payledger.issuer.settle", "outcome", outcome));
        }
    }
}
