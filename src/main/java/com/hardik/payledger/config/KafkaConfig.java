package com.hardik.payledger.config;

import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.settlement.MalformedEventException;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Topics and failure handling for settlement.
 *
 * <p>A failed settlement is redelivered {@code settlement-retries} times,
 * {@code settlement-retry-backoff-ms} apart, then published to
 * {@code <topic>.DLT} with the original payload and the exception in its headers.
 * Malformed messages and unknown payments skip the redeliveries: they can never succeed.
 */
@Configuration
public class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    /** Partition count for both topics; the DLT must have at least as many as the source. */
    private static final int PARTITIONS = 3;

    @Bean
    NewTopic transactionsTopic(@Value("${payledger.kafka.transactions-topic}") String topic) {
        return TopicBuilder.name(topic).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic transactionsDeadLetterTopic(@Value("${payledger.kafka.transactions-topic}") String topic) {
        return TopicBuilder.name(topic + ".DLT").partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    DefaultErrorHandler settlementErrorHandler(KafkaTemplate<String, String> kafka,
                                               MeterRegistry meters,
                                               @Value("${payledger.kafka.settlement-retry-backoff-ms}") long backoffMs,
                                               @Value("${payledger.kafka.settlement-retries}") long retries) {
        DeadLetterPublishingRecoverer deadLetter = new DeadLetterPublishingRecoverer(kafka);
        DefaultErrorHandler handler = new DefaultErrorHandler((record, exception) -> {
            log.error("Dead-lettering {}-{}@{} (payment {}): {}", record.topic(), record.partition(),
                    record.offset(), record.key(), rootCause(exception));
            deadLetter.accept(record, exception);
            meters.counter("payledger.settlement", "result", "dlq").increment();
        }, new FixedBackOff(backoffMs, retries));
        handler.addNotRetryableExceptions(MalformedEventException.class, PayLedgerException.class);
        // Spring Kafka doesn't log individual attempts; without this a redelivery is invisible.
        handler.setRetryListeners((record, exception, attempt) ->
                log.warn("Settlement delivery attempt {} failed for {}-{}@{} (payment {}): {}", attempt,
                        record.topic(), record.partition(), record.offset(), record.key(), rootCause(exception)));
        return handler;
    }

    /** The listener's exception arrives wrapped; the useful part is the innermost cause. */
    private static String rootCause(Exception exception) {
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(exception);
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }
}
