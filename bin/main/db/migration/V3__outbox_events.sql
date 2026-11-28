-- Transactional outbox: events are written in the same DB transaction as the
-- money movement, then published to Kafka by OutboxRelay. No event is lost if
-- the app dies after commit, and no event escapes for a rolled-back change.
CREATE TABLE outbox_events (
    id           BIGSERIAL    PRIMARY KEY,           -- publish order
    event_id     UUID         NOT NULL UNIQUE,       -- carried in the payload, for tracing/dedupe
    aggregate_id UUID         NOT NULL,              -- Kafka key: keeps one payment's events in order
    topic        VARCHAR(128) NOT NULL,
    event_type   VARCHAR(32)  NOT NULL,
    payload      TEXT         NOT NULL,
    created_at   BIGINT       NOT NULL DEFAULT extract(epoch FROM now()),
    published_at BIGINT
);

CREATE INDEX outbox_events_unpublished_idx ON outbox_events (id) WHERE published_at IS NULL;
