package com.hardik.payledger.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    /** Database sequence; the relay publishes in this order. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    /** Used as the Kafka message key, so all events of one payment land on one partition, in order. */
    @Column(name = "aggregate_id", nullable = false, updatable = false)
    private UUID aggregateId;

    @Column(nullable = false, length = 128, updatable = false)
    private String topic;

    @Column(name = "event_type", nullable = false, length = 32, updatable = false)
    private String eventType;

    @Column(nullable = false, columnDefinition = "text", updatable = false)
    private String payload;

    /** Epoch seconds (UTC). */
    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt;

    /** Epoch seconds (UTC); {@code null} until Kafka has acknowledged the event. */
    @Column(name = "published_at")
    private Long publishedAt;

    protected OutboxEvent() {
        // for JPA
    }

    private OutboxEvent(String topic, UUID aggregateId, UUID eventId, String eventType, String payload) {
        this.topic = topic;
        this.aggregateId = aggregateId;
        this.eventId = eventId;
        this.eventType = eventType;
        this.payload = payload;
        this.createdAt = Instant.now().getEpochSecond();
    }

    public static OutboxEvent create(String topic, UUID aggregateId, UUID eventId, String eventType, String payload) {
        return new OutboxEvent(topic, aggregateId, eventId, eventType, payload);
    }

    public void markPublished() {
        this.publishedAt = Instant.now().getEpochSecond();
    }

    public Long getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public UUID getAggregateId() {
        return aggregateId;
    }

    public String getTopic() {
        return topic;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public Long getPublishedAt() {
        return publishedAt;
    }
}
