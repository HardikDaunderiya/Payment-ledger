package com.hardik.payledger.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hardik.payledger.common.AfterCommit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Writes events to the outbox inside the caller's transaction. {@link OutboxRelay} publishes them. */
@Service
public class OutboxService {

    private final OutboxEventRepository repository;
    private final ObjectMapper objectMapper;
    private final OutboxRelay relay;

    public OutboxService(OutboxEventRepository repository, ObjectMapper objectMapper, OutboxRelay relay) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.relay = relay;
    }

    /** Must join the transaction that makes the change the event describes; never opens its own. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String topic, UUID aggregateId, UUID eventId, String eventType, Object payload) {
        try {
            repository.save(OutboxEvent.create(topic, aggregateId, eventId, eventType,
                    objectMapper.writeValueAsString(payload)));
            // After commit, so the relay never wakes for an event that rolled back (or isn't visible yet).
            AfterCommit.run(relay::wake);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize event " + eventId, e);
        }
    }
}
