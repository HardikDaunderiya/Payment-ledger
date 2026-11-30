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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Polls the outbox and publishes pending events to Kafka, oldest first.
 *
 * <p>Delivery is at-least-once: if the app dies after Kafka acknowledges an event
 * but before {@code published_at} commits, that event is sent again. Consumers
 * must tolerate duplicates (settlement does: a settled payment is skipped).
 *
 * <p>Polling backs off while there is nothing to send: after a poll that publishes nothing, the
 * next one waits twice as long, up to {@code payledger.outbox.max-idle-poll-ms}. Writing an event
 * calls {@link #wake()} after commit, so new payments still go out on the next tick. Locally the
 * ceiling equals the base interval (no back-off); the hosted deploy raises it so an idle app stops
 * querying Postgres and Neon's free compute can scale to zero.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final long sendTimeoutMillis;
    private final long pollIntervalMillis;
    private final long maxIdlePollMillis;
    private final LongSupplier nowMillis;

    /** Set from request threads after a commit that wrote an event; taken by the polling thread. Starts set, to sweep at startup. */
    private final AtomicBoolean wakeRequested = new AtomicBoolean(true);
    private long idleDelayMillis;
    private long nextPollAtMillis;

    @Autowired
    public OutboxRelay(OutboxEventRepository repository,
                       KafkaTemplate<String, String> kafka,
                       PlatformTransactionManager transactionManager,
                       @Value("${payledger.outbox.batch-size:100}") int batchSize,
                       @Value("${payledger.outbox.send-timeout-ms:10000}") long sendTimeoutMillis,
                       @Value("${payledger.outbox.poll-interval-ms:500}") long pollIntervalMillis,
                       @Value("${payledger.outbox.max-idle-poll-ms:500}") long maxIdlePollMillis) {
        this(repository, kafka, transactionManager, batchSize, sendTimeoutMillis,
                pollIntervalMillis, maxIdlePollMillis, System::currentTimeMillis);
    }

    /** Fixed polling, no back-off. */
    OutboxRelay(OutboxEventRepository repository, KafkaTemplate<String, String> kafka,
                PlatformTransactionManager transactionManager, int batchSize, long sendTimeoutMillis) {
        this(repository, kafka, transactionManager, batchSize, sendTimeoutMillis, 500, 500, System::currentTimeMillis);
    }

    OutboxRelay(OutboxEventRepository repository, KafkaTemplate<String, String> kafka,
                PlatformTransactionManager transactionManager, int batchSize, long sendTimeoutMillis,
                long pollIntervalMillis, long maxIdlePollMillis, LongSupplier nowMillis) {
        this.repository = repository;
        this.kafka = kafka;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.sendTimeoutMillis = sendTimeoutMillis;
        this.pollIntervalMillis = pollIntervalMillis;
        this.maxIdlePollMillis = Math.max(maxIdlePollMillis, pollIntervalMillis);
        this.nowMillis = nowMillis;
        this.idleDelayMillis = pollIntervalMillis;
    }

    /** An event was committed to the outbox: publish on the next tick, whatever the back-off. */
    public void wake() {
        wakeRequested.set(true);
    }

    /** Ticks every base interval; queries the outbox only when woken or when the back-off has run out. */
    @Scheduled(fixedDelayString = "${payledger.outbox.poll-interval-ms:500}")
    void poll() {
        long now = nowMillis.getAsLong();
        // Taken atomically: a wake that lands after this still sets the flag for the next tick,
        // and its event is already committed, so the query below may pick it up anyway.
        boolean woken = wakeRequested.getAndSet(false);
        if (!woken && now < nextPollAtMillis) {
            return;
        }
        int published = publishPending();
        if (published > 0 || woken) {
            idleDelayMillis = pollIntervalMillis;
        } else {
            idleDelayMillis = Math.min(idleDelayMillis * 2, maxIdlePollMillis);
        }
        nextPollAtMillis = now + idleDelayMillis;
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
