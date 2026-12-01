-- =====================================================
-- V3: PAYMENT ATTEMPT REQUEST REFERENCE
-- =====================================================

-- Application-generated reference for each attempt (e.g. ATT-ABC123-01),
-- used for traceability with the external payment host.
-- payment_attempt is empty when this runs, so NOT NULL needs no default.
ALTER TABLE payment_attempt
    ADD COLUMN request_reference VARCHAR(100) NOT NULL;

ALTER TABLE payment_attempt
    ADD CONSTRAINT uk_payment_attempt_request_reference
        UNIQUE (request_reference);
