# Sanlam Life Annuities – Payment Instruction Service

## 1. Project Overview

The Payment Instruction Service is a Spring Boot application that manages the lifecycle of annuity payment instructions.

It receives payment instructions from an upstream annuity system, validates them, stores them in PostgreSQL, and processes them asynchronously through RabbitMQ and an external Payment Host. The Payment Host is represented by an in-memory mock for this assessment.

The main goal is to process payments reliably, track their status, keep an audit history, and avoid duplicate payments when the external host fails or responds unexpectedly.

What is implemented:

- REST API with request validation and idempotency.
- PostgreSQL persistence with Flyway migrations.
- Transactional outbox, publisher confirms, and a scheduled outbox publisher.
- Asynchronous processing with RabbitMQ, including a dead-letter queue.
- Consumer idempotency through a `processed_event` table.
- Payment attempt and status history tracking.
- Manual reconciliation of uncertain outcomes using the original attempt reference.
- Automated unit tests.

What is **not** implemented is listed in section 9. It is a representative implementation, not a complete annuity platform.

## 2. Technology Stack

| Technology | Purpose |
|---|---|
| Java 21 | Programming language |
| Spring Boot 4.2.0 | Application framework |
| Spring Data JPA / Hibernate | Persistence |
| PostgreSQL 17 | System of record |
| Flyway | Database migrations |
| RabbitMQ 4 | Asynchronous messaging |
| Maven | Build |
| Docker Compose | Local PostgreSQL and RabbitMQ |
| JUnit 5, Mockito, AssertJ | Automated tests |

## 3. High-Level Architecture

```mermaid
flowchart TD
    A["Upstream Annuity System"] -->|"1. POST payment instruction"| B["REST API"]
    B --> C["Payment Instruction Service<br/>Validate request<br/>Check idempotency"]
    C -->|"2. Save instruction, history<br/>and outbox event (one transaction)"| D[("PostgreSQL<br/>System of Record")]
    D -->|"3. Pending outbox events"| E["Outbox Publisher<br/>(scheduled, every 5s)"]
    E -->|"4. Publish with confirms"| F["RabbitMQ"]
    F -->|"5. Consume event"| G["Consumer and<br/>Payment Execution Service"]
    G -->|"6. Submit payment"| H["Mock Payment Host"]
    H -->|"7. Result"| G
    G -->|"8. Update attempt, status, history"| D
    F -.->|"rejected events"| L["Dead-letter queue"]
    A -->|"9. Get status / request reconciliation"| B
    B --> I["Reconciliation<br/>(in Payment Execution Service)"]
    I -->|"Look up original attempt reference"| H
    I -->|"Update attempt, status, history"| D
```

PostgreSQL is the source of truth for payment state. RabbitMQ only transports work.

## 4. Database Design

Defined by Flyway migrations `V1`, `V2` and `V3`.

```mermaid
erDiagram
    PAYMENT_INSTRUCTION ||--o{ PAYMENT_ATTEMPT : has
    PAYMENT_INSTRUCTION ||--o{ PAYMENT_STATUS_HISTORY : records

    PAYMENT_INSTRUCTION {
        UUID instruction_id PK
        string annuity_id
        string client_id
        decimal payment_amount
        string payment_frequency
        int payment_day
        string bank_account_id
        string idempotency_key
        string source_system
        string payment_reference
        string payment_status
        timestamp created_at
        timestamp updated_at
    }

    PAYMENT_ATTEMPT {
        UUID attempt_id PK
        UUID instruction_id FK
        int attempt_number
        string request_reference
        string host_reference
        string request_status
        string response_status
        string error_code
        string error_description
        timestamp submitted_at
        timestamp completed_at
    }

    PAYMENT_STATUS_HISTORY {
        UUID history_id PK
        UUID instruction_id FK
        string previous_status
        string new_status
        string change_reason
        string correlation_id
        timestamp changed_at
    }

    OUTBOX_EVENT {
        UUID event_id PK
        UUID aggregate_id
        string event_type
        text payload
        string publish_status
        int retry_count
        timestamp created_at
        timestamp published_at
        string last_error
    }

    PROCESSED_EVENT {
        UUID event_id PK
        string event_type
        UUID aggregate_id
        timestamp processed_at
    }
```

`outbox_event` and `processed_event` are not linked by foreign keys. They are infrastructure tables keyed by event ID.

### Constraints

| Constraint | Purpose |
|---|---|
| `UNIQUE (source_system, idempotency_key)` | Prevents duplicate instructions from retried API calls. |
| `UNIQUE (payment_reference)` | Each instruction has one generated reference (`PAY-<uuid>`). |
| `UNIQUE (instruction_id, attempt_number)` | One row per attempt number. |
| `UNIQUE (request_reference)` on `payment_attempt` | Each attempt has its own reference (`ATT-<uuid>`). |
| `CHECK (payment_amount > 0)`, `CHECK (payment_day BETWEEN 1 AND 31)` | Basic data integrity in the database. |
| `processed_event.event_id` primary key | Rejects duplicate processing of the same event. |

Money is stored as `DECIMAL(19,2)`.

### Two references

- `payment_reference` is generated once per instruction. It is returned to the caller and included in the event.
- `request_reference` is generated per attempt. **This is the reference sent to the Payment Host and used for reconciliation.**

## 5. Payment Processing Flow

### Normal flow

```mermaid
sequenceDiagram
    participant U as Upstream System
    participant API as REST API
    participant DB as PostgreSQL
    participant O as Outbox Publisher
    participant MQ as RabbitMQ
    participant C as Consumer / Execution Service
    participant H as Mock Payment Host

    U->>API: POST (Idempotency-Key, X-Source-System)
    API->>DB: One transaction: instruction PENDING, history, outbox event
    API-->>U: 201 Created (status PENDING)

    O->>DB: Read PENDING outbox events
    O->>MQ: Publish (persistent)
    MQ-->>O: Publisher confirm
    O->>DB: Mark event PUBLISHED

    MQ->>C: Deliver event
    C->>DB: Tx 1: record processed_event, PENDING to PROCESSING, history
    C->>DB: Tx 2: create attempt (committed before host call)
    C->>H: Submit using attempt request_reference
    H-->>C: Result
    C->>DB: Tx 3: update attempt, instruction status, history
```

The attempt is committed **before** the host is called, so a record of the submission exists even if the application fails during the call.

### Timeout after the host processed the payment

```mermaid
sequenceDiagram
    participant C as Execution Service
    participant H as Payment Host
    participant DB as PostgreSQL
    participant R as Reconciliation (API call)

    C->>H: Submit (request_reference ATT-...)
    H->>H: Process payment
    H--xC: Response times out
    C->>DB: Attempt and instruction set to RECONCILIATION_PENDING

    R->>DB: Load latest attempt
    R->>H: Look up original request_reference
    H-->>R: ACCEPTED
    R->>DB: Attempt and instruction set to COMPLETED, history recorded
```

A timeout is treated as "outcome unknown", not "failed". Reconciliation looks up the original reference. It never submits a second payment and never creates a second attempt.

## 6. API Design

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/v1/payment-instructions` | Create a payment instruction |
| GET | `/api/v1/payment-instructions/{id}` | Retrieve an instruction and its status |
| GET | `/api/v1/annuities/{annuityId}/payment-instructions` | List instructions for an annuity, newest first (no pagination) |
| POST | `/api/v1/payment-instructions/{id}/reconciliation` | Reconcile an uncertain outcome |

### Create

Required headers: `Idempotency-Key`, `X-Source-System`.

```json
{
  "annuityId": "ANN-100245",
  "clientId": "C-78456",
  "paymentAmount": 18500.00,
  "paymentFrequency": "MONTHLY",
  "paymentDay": 25,
  "bankAccountId": "BA-4598"
}
```

Returns `201 Created` with a `Location` header and the instruction in status `PENDING`. This means the instruction has been durably saved and queued, not that the payment is complete.

### Idempotency

Duplicates are identified by `source_system` plus `Idempotency-Key`.

- Same key, same request: returns the existing instruction (also `201`, with the message "Payment instruction already exists.").
- Same key, different request: `409 Conflict`.

### Validation and errors

| Condition | Response |
|---|---|
| Missing or invalid fields (blank IDs, amount ≤ 0 or more than 2 decimals, day outside 1–31) | `400 Bad Request` (Bean Validation) |
| Instruction not found | `404 Not Found` |
| Idempotency key reused with a different request | `409 Conflict` |
| Reconciliation requested when not in `RECONCILIATION_PENDING` | `409 Conflict` |
| Reconciliation requested on a `COMPLETED` instruction | `200 OK`, no change |

`paymentFrequency` is validated as non-blank text only. Allowed values are not enforced.

## 7. Payment Status Management

| From | To | Trigger | Implemented |
|---|---|---|---|
| (new) | PENDING | Instruction created | Yes |
| PENDING | PROCESSING | Consumer picks up the event | Yes |
| PROCESSING | COMPLETED | Host returns ACCEPTED | Yes |
| PROCESSING | FAILED | Host returns REJECTED or TEMPORARY_FAILURE | Yes |
| PROCESSING | RECONCILIATION_PENDING | Timeout, unknown, or unrecognised host response | Yes |
| RECONCILIATION_PENDING | COMPLETED | Reconciliation: host confirms ACCEPTED | Yes |
| RECONCILIATION_PENDING | FAILED | Reconciliation: host confirms REJECTED | Yes |
| RECONCILIATION_PENDING | PENDING / PROCESSING | Host confirms not processed, safe retry | **No** |

Statuses are stored as strings. Allowed transitions are enforced by guard checks in the services rather than by a central state machine. Every transition writes a `payment_status_history` row.

## 8. Failure Handling

| Scenario | Behaviour |
|---|---|
| Host accepts | Attempt and instruction `COMPLETED`. |
| Host rejects | Attempt and instruction `FAILED`; code and description recorded. |
| Host temporarily unavailable | Attempt and instruction `FAILED`. **No automatic retry exists.** |
| Timeout (before or after host processing), unknown outcome, or error talking to the host | Instruction `RECONCILIATION_PENDING`. |
| Reconciliation finds ACCEPTED or REJECTED | Instruction resolved to `COMPLETED` or `FAILED`. |
| Reconciliation finds no host record or no definitive result | Instruction stays `RECONCILIATION_PENDING`; response says the outcome is still unknown. |
| RabbitMQ unavailable | Outbox events stay `PENDING` in PostgreSQL; `retry_count` and `last_error` are updated; they are published when the broker returns. |
| Duplicate message delivery | Ignored through `processed_event` (`INSERT ... ON CONFLICT DO NOTHING`). |
| Malformed event, missing instruction, or wrong status | Message rejected without requeue and routed to the dead-letter queue. |
| Other consumer exceptions (for example database unavailable) | Message is requeued and retried, without backoff. |

## 9. Known Limitations

Stated openly so they are not mistaken for features:

- **No retry policy.** `TEMPORARY_FAILURE` ends in `FAILED`. A host timeout before processing leaves the instruction in `RECONCILIATION_PENDING` with nothing to resolve it.
- **No automated reconciliation.** Reconciliation runs only when the endpoint is called. There is no scheduler and no alerting on stuck instructions.
- **No recovery of stuck `PROCESSING`.** If the application fails after the attempt is committed but before the result is saved, the instruction stays `PROCESSING` and the redelivered event is ignored by `processed_event`. A recovery job would move stale `PROCESSING` instructions with an open attempt to `RECONCILIATION_PENDING`.
- **Per-attempt host reference.** A future retry would use a new `request_reference`, so host-side idempotency alone would not protect against a duplicate. A production design should send one stable reference per payment to the host (for example `payment_reference`).
- **Mock host.** Records are in memory and lost on restart; the real host must provide durable status lookup.
- **No eligibility checks.** Annuity status, client ownership and bank-account validity are assumed to be handled by authoritative upstream systems.
- **No authentication or authorisation.**
- **Concurrent requests with the same key** are protected by the database unique constraint, but the losing request is not translated into a clean response.
- **Outbox publisher** has no maximum retry count or backoff, and its in-flight tracking is per application instance. Duplicate publishes are tolerated by consumer idempotency.
- **No pagination** on the list endpoint.

## 10. Production Readiness and Monitoring

Proposed approach. The current code does not include Spring Boot Actuator, metrics, tracing or alerting.

| Area | Proposed approach |
|---|---|
| Logging | Structured logs with correlation ID and instruction ID; mask client and bank identifiers. |
| Metrics | Micrometer with Prometheus and Grafana: payments by status, failures, processing time, queue depth, pending outbox events. |
| Tracing | OpenTelemetry, with trace context propagated through RabbitMQ. |
| Alerting | Instructions stuck in `RECONCILIATION_PENDING` or `PROCESSING`, DLQ messages, outbox backlog, failure rate. |
| Health checks | Spring Boot Actuator liveness and readiness probes. |
| Data protection | No sensitive data in logs, secrets in a secrets manager, TLS, restricted access. |

Local development logging is verbose (SQL and bind parameters). It must be switched off before any shared or production use, because it can record client and bank identifiers.

### Example: investigating a problem at 02:00

1. Check dashboards for failures and stuck instructions.
2. Check the RabbitMQ queue, the dead-letter queue and `outbox_event` rows still `PENDING`.
3. Search logs by instruction ID or correlation ID.
4. Check whether the Payment Host is responding.
5. Reconcile uncertain payments before any further submission.

## 11. Automated Tests

`PaymentInstructionServiceTest` contains six unit tests using JUnit 5, Mockito and AssertJ with mocked repositories and the real mock host:

| Test | What it verifies |
|---|---|
| Valid instruction | Validated, persisted once, with history and outbox event. |
| Invalid instruction | Each Bean Validation rule rejects bad data. |
| Duplicate idempotency key | Existing instruction returned; no new instruction, history or outbox row. |
| Successful payment | Attempt and instruction `COMPLETED`. |
| Rejected payment | Attempt and instruction `FAILED`; no extra attempt. |
| Timeout reconciliation | Reconciled to `COMPLETED` with one attempt and one host submission; repeat reconciliation changes nothing. |

`PaymentInstructionServiceApplicationTests` is a Spring context-load test. It needs PostgreSQL and RabbitMQ running (`docker compose up -d` first).

Not covered: the unique constraints, the outbox transaction, the publisher, the consumer, reconciliation paths other than timeout-then-accepted, the 409 conflict for a reused key, and any end-to-end flow against PostgreSQL and RabbitMQ. The API flows were also exercised manually.

## 12. Assumptions and Scope

- The upstream platform supplies annuity, client, amount, frequency, day and bank-account reference. This service does not recalculate them.
- Each request carries an `Idempotency-Key`; the key identifies one logical instruction for a given source system.
- The Payment Host is a mock with configurable outcomes (`sanlam.payment.mock.outcome`): `SUCCESS`, `REJECTED`, `TEMPORARY_FAILURE`, `TIMEOUT_BEFORE_PROCESSING`, `TIMEOUT_AFTER_PROCESSING`, `UNKNOWN`.
- The month-end rule for `paymentDay` 29–31 is a business decision and is not implemented; any value from 1 to 31 is accepted.

## 13. Running the Application

Prerequisites: Java 21, Maven, Docker and Docker Compose.

```bash
# 1. Start PostgreSQL (port 5433) and RabbitMQ
docker compose up -d

# 2. Run the application (Flyway migrations run on startup)
mvn spring-boot:run

# 3. Run tests (infrastructure from step 1 must be running)
mvn clean test

# 4. Build
mvn clean package
```

- Application: `http://localhost:8080`
- RabbitMQ management UI: `http://localhost:15672`
- Local development credentials are in `docker-compose.yml` and `application.properties`. They are for local use only.

### Trying the timeout scenario

1. Set `sanlam.payment.mock.outcome=TIMEOUT_AFTER_PROCESSING` in `application.properties` and start the application.
2. Create an instruction:

```bash
curl -i -X POST http://localhost:8080/api/v1/payment-instructions \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-001" \
  -H "X-Source-System: ANNUITY-PLATFORM" \
  -d '{"annuityId":"ANN-100245","clientId":"C-78456","paymentAmount":18500.00,"paymentFrequency":"MONTHLY","paymentDay":25,"bankAccountId":"BA-4598"}'
```

3. Poll `GET /api/v1/payment-instructions/{id}` until the status is `RECONCILIATION_PENDING` (the outbox publisher runs every 5 seconds).
4. Call `POST /api/v1/payment-instructions/{id}/reconciliation`. The status becomes `COMPLETED` with no second attempt.

## 14. Project Structure

```text
src/main/java/za/co/sanlam/lifeannuities
├── controller        REST controllers
├── service           Instruction service, execution/reconciliation, event handler, mock host
├── entity            JPA entities
├── domain/entity     ProcessedEvent
├── repository        Spring Data repositories
├── dto
│   ├── request
│   ├── response
│   └── event
├── messaging/consumer  RabbitMQ consumer
├── outbox            Scheduled outbox publisher
└── config            RabbitMQ topology (exchange, queue, dead-letter queue)

src/main/resources/db/migration   Flyway migrations V1–V3
```

## 15. AI Usage 

### How AI was used

| Tool | Used for |
|---|---|
| ChatGPT | Breaking down the case-study requirements and drafting the architecture diagrams. |
| Kiro | Writing the automated unit tests and the Postman test data, creating the Docker Compose setup from my requirements, doing much of the code generation for the application, and cleaning up the code. |
| Claude | Writing and reviewing the documentation (README, walkthrough), and checking the documents against the code. |

AI did some of the code generation. I treated its output as a draft that I had to understand and verify, not as a finished result.


## 16. Conclusion

The service shows how to accept payment instructions durably, process them asynchronously, track every attempt and status change, and handle an uncertain host outcome safely. 