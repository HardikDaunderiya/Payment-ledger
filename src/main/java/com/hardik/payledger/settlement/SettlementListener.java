package com.hardik.payledger.settlement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code payledger.transactions} as consumer group {@code settlement}.
 * Failures are handled by the container's error handler (see KafkaConfig):
 * issuer failures are redelivered then dead-lettered; malformed messages and
 * unknown payments are dead-lettered at once.
 */
@Component
public class SettlementListener {

    private static final Logger log = LoggerFactory.getLogger(SettlementListener.class);

    private final SettlementService settlement;
    private final ObjectMapper objectMapper;

    public SettlementListener(SettlementService settlement, ObjectMapper objectMapper) {
        this.settlement = settlement;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "settlement", topics = "${payledger.kafka.transactions-topic}", groupId = "settlement")
    public void onMessage(String message) {
        TransactionEvent event = parse(message);
        if (event.type() != TransactionType.CAPTURE) {
            log.debug("Ignoring {} event {}", event.type(), event.eventId());
            return;
        }
        MDC.put("transactionId", event.transactionId().toString());
        try {
            settlement.settle(event);
        } finally {
            MDC.remove("transactionId");
        }
    }

    private TransactionEvent parse(String message) {
        TransactionEvent event;
        try {
            event = objectMapper.readValue(message, TransactionEvent.class);
        } catch (JsonProcessingException e) {
            throw new MalformedEventException("Unparseable settlement event", e);
        }
        if (event.transactionId() == null || event.type() == null) {
            throw new MalformedEventException("Settlement event is missing transactionId or type", null);
        }
        return event;
    }
}
