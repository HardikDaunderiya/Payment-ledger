package com.hardik.payledger.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The API starts and takes payments while its Kafka host doesn't resolve, as when Aiven powers
 * off its free Kafka (2026-12-20): until then the settlement consumer failed to construct during
 * startup and the app exited, so the whole API was down.
 *
 * <p>Only the consumer and producer point at the unresolvable host ({@code .invalid} never
 * resolves); the shared containers stay as they are. The context is closed afterwards so its
 * relay and listener retries don't run alongside the other test classes.
 */
@TestPropertySource(properties = {
        "spring.kafka.consumer.bootstrap-servers=kafka.invalid:9092",
        "spring.kafka.producer.bootstrap-servers=kafka.invalid:9092",
        "payledger.kafka.listener-start-retry-ms=500",
        "logging.level.org.apache.kafka=ERROR",
})
@DirtiesContext
class KafkaUnreachableIT extends IntegrationTest {

    @Autowired
    private KafkaListenerEndpointRegistry listeners;

    @Test
    void apiStartsAndCapturesWhileKafkaCannotBeResolved() {
        assertThat(get("/actuator/health/liveness").path("status").asText()).isEqualTo("UP");

        String paymentId = capturedPayment(fundedUser(10_000), merchant(), 2_500);

        // Settlement waits: the event stays in the outbox until Kafka is reachable.
        assertThat(status(paymentId)).isEqualTo("CAPTURED");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ?::uuid AND published_at IS NULL",
                Long.class, paymentId)).isEqualTo(1);
        assertThat(listeners.getListenerContainers()).noneMatch(MessageListenerContainer::isRunning);
    }
}
