package com.hardik.payledger.config;

import org.apache.kafka.common.config.ConfigException;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaHeartbeatTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-24T12:00:00Z"), ZoneOffset.UTC);
    private final KafkaHeartbeat heartbeat = new KafkaHeartbeat(kafka, "payledger.heartbeat", 1_000, clock);

    @Test
    void writesATimestampedMessageToTheHeartbeatTopic() {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));

        assertThat(heartbeat.beat()).isTrue();

        verify(kafka).send("payledger.heartbeat", "api", "{\"at\":\"2026-12-24T12:00:00Z\"}");
    }

    @Test
    void aFailedSendIsReportedNotThrown() {
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        assertThat(heartbeat.beat()).isFalse();
    }

    @Test
    void anUnresolvableKafkaHostIsReportedNotThrown() {
        // The producer is created on the first send, and its constructor throws when no host resolves.
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenThrow(new ConfigException("No resolvable bootstrap urls given in bootstrap.servers"));

        assertThatCode(heartbeat::beat).doesNotThrowAnyException();
        assertThat(heartbeat.beat()).isFalse();
    }
}
