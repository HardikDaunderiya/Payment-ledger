package com.hardik.payledger.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Polls the outbox and publishes pending events to Kafka, oldest first.
 *
 * <p>Delivery is at-least-once: if the app dies after Kafka acknowledges an event
 * but before {@code published_at} commits, that event is sent again. Consumers
 * must tolerate duplicates (settlement does: a settled payment is skipped).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final long sendTimeoutMillis;

    @Autowired
    public OutboxRelay(OutboxEventRepository repository,
                       KafkaTemplate<String, String> kafka,
                       PlatformTransactionManager transactionManager,
                       @Value("${payledger.outbox.batch-size:100}") int batchSize,
                       @Value("${payledger.outbox.send-timeout-ms:10000}") long sendTimeoutMillis) {
        this.repository = repository;
        this.kafka = kafka;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.sendTimeoutMillis = sendTimeoutMillis;
    }

    @Scheduled(fixedDelayString = "${payledger.outbox.poll-interval-ms:500}")
    void poll() {
        publishPending();
    }

    /**
     * Publishes one batch. Stops at the first failed send, so events behind it
     * are not published ahead of it; everything left is retried on the next poll.
     *
     * @return how many events were published
     */
    public int publishPending() {
        Integer published = transactionTemplate.execute(status -> {
            List<OutboxEvent> batch = repository.lockNextUnpublished(batchSize);
            int sent = 0;
            for (OutboxEvent event : batch) {
                if (!send(event)) {
                    break;
                }
                event.markPublished(); // managed entity: written when this transaction commits
                sent++;
            }
            return sent;
        });
        return published == null ? 0 : published;
    }

    private boolean send(OutboxEvent event) {
        try {
            kafka.send(event.getTopic(), event.getAggregateId().toString(), event.getPayload())
                    .get(sendTimeoutMillis, TimeUnit.MILLISECONDS);
            log.debug("Published outbox event {} ({}) to {}", event.getEventId(), event.getEventType(), event.getTopic());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("Could not publish outbox event {}; will retry on the next poll: {}",
                    event.getEventId(), e.getMessage());
            return false;
        }
    }
}
