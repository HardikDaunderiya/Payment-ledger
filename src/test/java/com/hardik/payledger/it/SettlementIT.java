package com.hardik.payledger.it;

import com.hardik.payledger.settlement.IssuerGateway;
import com.hardik.payledger.settlement.StubIssuerClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * PRD Section 14, integration scenarios 6–8: capture → Kafka → settlement, the
 * dead-letter topic, and the issuer circuit breaker, against real Kafka.
 */
class SettlementIT extends IntegrationTest {

    @Autowired
    private StubIssuerClient issuer;

    @Autowired
    private IssuerGateway gateway;

    @Autowired
    private MeterRegistry meters;

    private String user;
    private String merchant;

    @BeforeEach
    void startFromAQuietHealthySystem() {
        awaitSettlementIdle();
        issuer.configure(0, 0.0);
        gateway.resetBreaker();
        user = fundedUser(100_000);
        merchant = merchant();
    }

    @AfterEach
    void restoreTheIssuer() {
        issuer.configure(0, 0.0);
        awaitSettlementIdle();
        gateway.resetBreaker();
    }

    @Test
    void captureIsPublishedAndSettledAsynchronously() {
        String paymentId = capturedPayment(user, merchant, 2_500);

        awaitStatus(paymentId, "SETTLED");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ?::uuid AND published_at IS NOT NULL",
                Long.class, paymentId)).isEqualTo(1);
    }

    @Test
    void issuerFailingPastEveryRetryDeadLettersTheEvent() {
        issuer.configure(0, 1.0);

        String paymentId = capturedPayment(user, merchant, 2_500);

        ConsumerRecord<String, String> dead = awaitDeadLetterFor(paymentId);
        assertThat(headersOf(dead)).contains("IssuerUnavailableException");
        assertThat(status(paymentId)).isEqualTo("CAPTURED"); // not settled, not lost: replayable from the DLT
        // 3 attempts x 3 deliveries = 9 calls, under the breaker's 10-call minimum.
        assertThat(gateway.breakerState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void sustainedIssuerFailureOpensTheBreakerAndParksPaymentsInPendingSettlement() {
        issuer.configure(0, 1.0);
        awaitDeadLetterFor(capturedPayment(user, merchant, 1_000)); // first failure burns 9 calls

        String parked = capturedPayment(user, merchant, 1_000);    // 10th call fails: the breaker opens
        awaitStatus(parked, "PENDING_SETTLEMENT");
        assertThat(gateway.breakerState()).isEqualTo(CircuitBreaker.State.OPEN);

        long issuerCallsBefore = issuerCalls();
        String deferred = capturedPayment(user, merchant, 1_000);
        awaitStatus(deferred, "PENDING_SETTLEMENT");
        assertThat(issuerCalls()).as("issuer calls while the breaker is open").isEqualTo(issuerCallsBefore);
    }

    private ConsumerRecord<String, String> awaitDeadLetterFor(String paymentId) {
        return await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500))
                .until(() -> deadLetters().stream().filter(r -> r.value().contains(paymentId)).findFirst().orElse(null),
                        record -> record != null);
    }

    private static String headersOf(ConsumerRecord<String, String> record) {
        return StreamSupport.stream(record.headers().spliterator(), false)
                .map(Header::value)
                .map(value -> new String(value, StandardCharsets.UTF_8))
                .reduce("", String::concat);
    }

    private long issuerCalls() {
        return meters.find("payledger.issuer.settle").timers().stream().mapToLong(Timer::count).sum();
    }
}
