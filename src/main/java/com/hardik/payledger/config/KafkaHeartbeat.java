package com.hardik.payledger.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.TimeUnit;

/**
 * Writes a small message to {@code payledger.kafka.heartbeat-topic} when the app starts and every
 * {@code payledger.kafka.heartbeat-interval-ms} while it runs.
 *
 * <p>Aiven powers off a free Kafka service when nothing is produced or consumed for a while, and
 * the API sleeps on Render's free plan most of the day. The "Wake the API" workflow wakes it a few
 * times a day, and each start sends a heartbeat, so Kafka sees traffic. Nothing reads the topic.
 * A failed send is logged and skipped; it never affects payments.
 */
@Component
public class KafkaHeartbeat {

    private static final Logger log = LoggerFactory.getLogger(KafkaHeartbeat.class);

    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final long sendTimeoutMillis;
    private final Clock clock;

    @Autowired
    public KafkaHeartbeat(KafkaTemplate<String, String> kafka,
                          @Value("${payledger.kafka.heartbeat-topic}") String topic,
                          @Value("${payledger.outbox.send-timeout-ms:10000}") long sendTimeoutMillis) {
        this(kafka, topic, sendTimeoutMillis, Clock.systemUTC());
    }

    KafkaHeartbeat(KafkaTemplate<String, String> kafka, String topic, long sendTimeoutMillis, Clock clock) {
        this.kafka = kafka;
        this.topic = topic;
        this.sendTimeoutMillis = sendTimeoutMillis;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 0, fixedDelayString = "${payledger.kafka.heartbeat-interval-ms}")
    void scheduled() {
        beat();
    }

    /** Sends one heartbeat; true if Kafka acknowledged it. */
    boolean beat() {
        try {
            kafka.send(topic, "api", "{\"at\":\"" + clock.instant() + "\"}")
                    .get(sendTimeoutMillis, TimeUnit.MILLISECONDS);
            log.info("Kafka heartbeat sent to {}", topic);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
            log.warn("Kafka heartbeat to {} failed: {}: {}", topic, cause.getClass().getSimpleName(), cause.getMessage());
            return false;
        }
    }
}
