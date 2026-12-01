-- =====================================================
-- V2: PROCESSED EVENT (consumer idempotency)
-- =====================================================

-- Records every event the consumer has processed.
-- The primary key on event_id rejects duplicates at the database level.
CREATE TABLE processed_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    processed_at TIMESTAMP NOT NULL
);

CREATE INDEX idx_processed_event_aggregate
    ON processed_event(aggregate_id);
