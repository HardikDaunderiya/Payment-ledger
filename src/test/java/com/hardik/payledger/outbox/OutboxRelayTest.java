package com.hardik.payledger.outbox;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRelayTest {

    private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxRelay relay = new OutboxRelay(repository, kafka, mock(PlatformTransactionManager.class), 100, 1_000);

    private final OutboxEvent first = event("{\"n\":1}");
    private final OutboxEvent second = event("{\"n\":2}");
    private final OutboxEvent third = event("{\"n\":3}");

    @Test
    void publishesPendingEventsInOrderKeyedByAggregateAndMarksThemPublished() {
        when(repository.lockNextUnpublished(anyInt())).thenReturn(List.of(first, second, third));
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));

        int published = relay.publishPending();

        assertThat(published).isEqualTo(3);
        var order = inOrder(kafka);
        order.verify(kafka).send("payledger.transactions", first.getAggregateId().toString(), "{\"n\":1}");
        order.verify(kafka).send("payledger.transactions", second.getAggregateId().toString(), "{\"n\":2}");
        order.verify(kafka).send("payledger.transactions", third.getAggregateId().toString(), "{\"n\":3}");
        assertThat(List.of(first, second, third)).allMatch(e -> e.getPublishedAt() != null);
    }

    @Test
    void stopsAtTheFirstFailedSendSoLaterEventsAreNotPublishedOutOfOrder() {
        when(repository.lockNextUnpublished(anyInt())).thenReturn(List.of(first, second, third));
        when(kafka.send(anyString(), eq(first.getAggregateId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(kafka.send(anyString(), eq(second.getAggregateId().toString()), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        int published = relay.publishPending();

        assertThat(published).isEqualTo(1);
        assertThat(first.getPublishedAt()).isNotNull();
        assertThat(second.getPublishedAt()).isNull();
        assertThat(third.getPublishedAt()).isNull();
        verify(kafka, never()).send(anyString(), eq(third.getAggregateId().toString()), anyString());
    }

    @Test
    void aSendThatThrowsImmediatelyIsTreatedLikeAFailedSend() {
        // KafkaTemplate throws synchronously when it can't even fetch broker metadata.
        when(repository.lockNextUnpublished(anyInt())).thenReturn(List.of(first));
        when(kafka.send(anyString(), anyString(), anyString())).thenThrow(new RuntimeException("metadata timeout"));

        assertThat(relay.publishPending()).isZero();
        assertThat(first.getPublishedAt()).isNull();
    }

    @Test
    void nothingPendingPublishesNothing() {
        when(repository.lockNextUnpublished(anyInt())).thenReturn(List.of());

        assertThat(relay.publishPending()).isZero();
    }

    private static OutboxEvent event(String payload) {
        return OutboxEvent.create("payledger.transactions", UUID.randomUUID(), UUID.randomUUID(), "CAPTURE", payload);
    }
}
