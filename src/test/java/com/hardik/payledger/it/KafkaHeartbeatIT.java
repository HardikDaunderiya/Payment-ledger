package com.hardik.payledger.it;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The app writes a heartbeat to Kafka when it starts, so a free Kafka that powers off when idle sees traffic. */
class KafkaHeartbeatIT extends IntegrationTest {

    @Test
    void aHeartbeatReachesKafkaOnStartup() {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).untilAsserted(() ->
                assertThat(records("payledger.heartbeat"))
                        .anySatisfy(r -> assertThat(r.value()).startsWith("{\"at\":\"")));
    }
}
