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
import org.springframework.kafka.core.KafkaAdmin;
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
 *
 * <p>The app creates its topics on startup (these two and the heartbeat's) unless
 * {@code payledger.kafka.create-topics} is false, as on hosted Kafka where they are created in
 * the provider's console. That switch is
 * read at runtime: a condition on the beans would be fixed when the native image is compiled.
 */
@Configuration
public class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    KafkaConfig(KafkaAdmin admin, @Value("${payledger.kafka.create-topics}") boolean createTopics) {
        admin.setAutoCreate(createTopics);
    }

    @Bean
    NewTopic transactionsTopic(@Value("${payledger.kafka.transactions-topic}") String topic,
                               @Value("${payledger.kafka.partitions}") int partitions) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
    }

    /** Same partition count as the source: the recoverer publishes to the record's own partition. */
    @Bean
    NewTopic transactionsDeadLetterTopic(@Value("${payledger.kafka.transactions-topic}") String topic,
                                         @Value("${payledger.kafka.partitions}") int partitions) {
        return TopicBuilder.name(topic + ".DLT").partitions(partitions).replicas(1).build();
    }

    /** For KafkaHeartbeat; nothing consumes it, so one partition. */
    @Bean
    NewTopic heartbeatTopic(@Value("${payledger.kafka.heartbeat-topic}") String topic) {
        return TopicBuilder.name(topic).partitions(1).replicas(1).build();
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
