-- =====================================================
-- V1: SANLAM PAYMENT INSTRUCTION DATABASE
-- =====================================================

-- 1. PAYMENT INSTRUCTION
CREATE TABLE payment_instruction (
    instruction_id UUID PRIMARY KEY,
    annuity_id VARCHAR(50) NOT NULL,
    client_id VARCHAR(50) NOT NULL,
    payment_amount DECIMAL(19,2) NOT NULL,
    payment_frequency VARCHAR(20) NOT NULL,
    payment_day INTEGER NOT NULL,
    bank_account_id VARCHAR(50) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    source_system VARCHAR(50) NOT NULL,
    payment_reference VARCHAR(100) NOT NULL,
    payment_status VARCHAR(30) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP,

    CONSTRAINT uk_payment_source_idempotency
        UNIQUE (source_system, idempotency_key),

    CONSTRAINT uk_payment_reference
        UNIQUE (payment_reference),

    CONSTRAINT chk_payment_amount
        CHECK (payment_amount > 0),

    CONSTRAINT chk_payment_day
        CHECK (payment_day BETWEEN 1 AND 31)
);


-- 2. PAYMENT ATTEMPT
CREATE TABLE payment_attempt (
    attempt_id UUID PRIMARY KEY,
    instruction_id UUID NOT NULL,
    attempt_number INTEGER NOT NULL,
    host_reference VARCHAR(100),
    request_status VARCHAR(30),
    response_status VARCHAR(30),
    error_code VARCHAR(50),
    error_description VARCHAR(500),
    submitted_at TIMESTAMP,
    completed_at TIMESTAMP,

    CONSTRAINT fk_attempt_instruction
        FOREIGN KEY (instruction_id)
        REFERENCES payment_instruction(instruction_id),

    CONSTRAINT uk_instruction_attempt_number
        UNIQUE (instruction_id, attempt_number)
);


-- 3. PAYMENT STATUS HISTORY
CREATE TABLE payment_status_history (
    history_id UUID PRIMARY KEY,
    instruction_id UUID NOT NULL,
    previous_status VARCHAR(30),
    new_status VARCHAR(30) NOT NULL,
    change_reason VARCHAR(500),
    correlation_id VARCHAR(100),
    changed_at TIMESTAMP NOT NULL,

    CONSTRAINT fk_history_instruction
        FOREIGN KEY (instruction_id)
        REFERENCES payment_instruction(instruction_id)
);


-- 4. OUTBOX EVENT
CREATE TABLE outbox_event (
    event_id UUID PRIMARY KEY,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    payload TEXT NOT NULL,
    publish_status VARCHAR(30) NOT NULL,
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL,
    published_at TIMESTAMP,
    last_error VARCHAR(1000)
);


-- =====================================================
-- INDEXES
-- =====================================================

CREATE INDEX idx_payment_instruction_annuity
    ON payment_instruction(annuity_id);

CREATE INDEX idx_payment_instruction_status
    ON payment_instruction(payment_status);

CREATE INDEX idx_payment_attempt_instruction
    ON payment_attempt(instruction_id);

CREATE INDEX idx_payment_history_instruction
    ON payment_status_history(instruction_id, changed_at);

CREATE INDEX idx_outbox_publish_status
    ON outbox_event(publish_status, created_at);
