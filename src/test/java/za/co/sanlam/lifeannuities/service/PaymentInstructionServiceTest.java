package za.co.sanlam.lifeannuities.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import za.co.sanlam.lifeannuities.dto.event.PaymentInstructionCreatedEvent;
import za.co.sanlam.lifeannuities.dto.request.PaymentInstructionRequest;
import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;
import za.co.sanlam.lifeannuities.entity.OutboxEvent;
import za.co.sanlam.lifeannuities.entity.PaymentAttempt;
import za.co.sanlam.lifeannuities.entity.PaymentInstruction;
import za.co.sanlam.lifeannuities.entity.PaymentStatusHistory;
import za.co.sanlam.lifeannuities.repository.OutboxEventRepository;
import za.co.sanlam.lifeannuities.repository.PaymentAttemptRepository;
import za.co.sanlam.lifeannuities.repository.PaymentInstructionRepository;
import za.co.sanlam.lifeannuities.repository.PaymentStatusHistoryRepository;

/**
 * Unit tests for payment instruction creation, validation, execution and
 * reconciliation.
 *
 * These tests use Mockito in-memory repositories and the real
 * MockPaymentService. They do not start Spring and never touch PostgreSQL
 * or RabbitMQ.
 */
class PaymentInstructionServiceTest {

    private static final String SOURCE_SYSTEM = "ANNUITY_PLATFORM";

    private PaymentInstructionRepository instructionRepository;
    private PaymentStatusHistoryRepository historyRepository;
    private OutboxEventRepository outboxEventRepository;
    private PaymentAttemptRepository attemptRepository;
    private PlatformTransactionManager transactionManager;

    private ObjectMapper objectMapper;
    private Validator validator;

    // The host used by the execution tests (a spy around the real mock host).
    private MockPaymentService mockHost;

    // In-memory record of everything the services persist.
    private final List<PaymentInstruction> savedInstructions = new ArrayList<>();
    private final List<PaymentStatusHistory> savedHistory = new ArrayList<>();
    private final List<OutboxEvent> savedOutboxEvents = new ArrayList<>();
    private final List<PaymentAttempt> attempts = new ArrayList<>();

    @BeforeEach
    void setUp() {

        instructionRepository = mock(PaymentInstructionRepository.class);
        historyRepository = mock(PaymentStatusHistoryRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        attemptRepository = mock(PaymentAttemptRepository.class);
        transactionManager = mock(PlatformTransactionManager.class);

        objectMapper = JsonMapper.builder().build();
        validator = Validation.buildDefaultValidatorFactory().getValidator();

        // Behaves like save(): assigns the generated ID and timestamps that
        // Hibernate would normally assign.
        when(instructionRepository.save(any(PaymentInstruction.class)))
                .thenAnswer(invocation -> {
                    PaymentInstruction instruction = invocation.getArgument(0);

                    if (instruction.getInstructionId() == null) {
                        instruction.setInstructionId(UUID.randomUUID());
                    }
                    if (instruction.getCreatedAt() == null) {
                        instruction.setCreatedAt(LocalDateTime.now());
                    }
                    if (!savedInstructions.contains(instruction)) {
                        savedInstructions.add(instruction);
                    }
                    return instruction;
                });

        when(historyRepository.save(any(PaymentStatusHistory.class)))
                .thenAnswer(invocation -> {
                    PaymentStatusHistory history = invocation.getArgument(0);
                    savedHistory.add(history);
                    return history;
                });

        when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> {
                    OutboxEvent event = invocation.getArgument(0);
                    savedOutboxEvents.add(event);
                    return event;
                });

        when(attemptRepository.save(any(PaymentAttempt.class)))
                .thenAnswer(invocation -> {
                    PaymentAttempt attempt = invocation.getArgument(0);

                    if (attempt.getAttemptId() == null) {
                        attempt.setAttemptId(UUID.randomUUID());
                    }
                    if (!attempts.contains(attempt)) {
                        attempts.add(attempt);
                    }
                    return attempt;
                });

        when(attemptRepository
                .findTopByPaymentInstructionInstructionIdOrderByAttemptNumberDesc(
                        any(UUID.class)))
                .thenAnswer(invocation -> attempts.stream()
                        .max(Comparator.comparing(PaymentAttempt::getAttemptNumber)));

        when(attemptRepository.findById(any(UUID.class)))
                .thenAnswer(invocation -> attempts.stream()
                        .filter(attempt -> attempt.getAttemptId()
                                .equals(invocation.getArgument(0)))
                        .findFirst());
    }

    // ------------------------------------------------------------------
    // 1. Creation
    // ------------------------------------------------------------------

    @Test
    void shouldCreateAndPersistValidPaymentInstruction() {

        PaymentInstructionRequest request = validRequest();

        // A valid request must pass Bean Validation (the controller's @Valid).
        assertThat(validator.validate(request)).isEmpty();

        when(instructionRepository.findBySourceSystemAndIdempotencyKey(
                SOURCE_SYSTEM, "KEY-NEW-1")).thenReturn(Optional.empty());

        PaymentInstructionResponse response =
                paymentInstructionService().createPaymentInstruction(
                        request, "KEY-NEW-1", SOURCE_SYSTEM);

        // Response
        assertThat(response.getInstructionId()).isNotNull();
        assertThat(response.getPaymentStatus()).isEqualTo("PENDING");
        assertThat(response.getPaymentReference()).startsWith("PAY-");
        assertThat(response.getAnnuityId()).isEqualTo("ANN-100245");
        assertThat(response.getPaymentAmount()).isEqualByComparingTo("1500.00");
        assertThat(response.getMessage())
                .isEqualTo("Payment instruction accepted successfully.");

        // The instruction was persisted exactly once, with the idempotency data.
        assertThat(savedInstructions).hasSize(1);
        PaymentInstruction saved = savedInstructions.get(0);
        assertThat(saved.getIdempotencyKey()).isEqualTo("KEY-NEW-1");
        assertThat(saved.getSourceSystem()).isEqualTo(SOURCE_SYSTEM);
        assertThat(saved.getPaymentStatus()).isEqualTo("PENDING");
        assertThat(saved.getClientId()).isEqualTo("C-78456");
        assertThat(saved.getPaymentDay()).isEqualTo(25);
        assertThat(saved.getBankAccountId()).isEqualTo("BA-4600");

        // The initial status transition was recorded.
        assertThat(savedHistory).hasSize(1);
        assertThat(savedHistory.get(0).getPreviousStatus()).isNull();
        assertThat(savedHistory.get(0).getNewStatus()).isEqualTo("PENDING");
        assertThat(savedHistory.get(0).getPaymentInstruction()).isSameAs(saved);

        // One outbox event, in the same unit of work, carrying the event contract.
        assertThat(savedOutboxEvents).hasSize(1);
        OutboxEvent outbox = savedOutboxEvents.get(0);
        assertThat(outbox.getEventType()).isEqualTo("PAYMENT_INSTRUCTION_CREATED");
        assertThat(outbox.getPublishStatus()).isEqualTo("PENDING");
        assertThat(outbox.getRetryCount()).isZero();
        assertThat(outbox.getAggregateId()).isEqualTo(saved.getInstructionId());

        PaymentInstructionCreatedEvent event = objectMapper.readValue(
                outbox.getPayload(), PaymentInstructionCreatedEvent.class);

        assertThat(event.getEventId()).isEqualTo(outbox.getEventId());
        assertThat(event.getEventType()).isEqualTo("PAYMENT_INSTRUCTION_CREATED");
        assertThat(event.getInstructionId()).isEqualTo(saved.getInstructionId());
        assertThat(event.getAnnuityId()).isEqualTo("ANN-100245");
        assertThat(event.getPaymentAmount()).isEqualByComparingTo("1500.00");
        assertThat(event.getPaymentReference()).isEqualTo(saved.getPaymentReference());
    }

    // ------------------------------------------------------------------
    // 2. Validation
    // ------------------------------------------------------------------

    @Test
    void shouldRejectInvalidPaymentInstruction() {

        // Every field invalid at once.
        PaymentInstructionRequest request = new PaymentInstructionRequest();
        request.setAnnuityId("  ");
        request.setClientId(null);
        request.setPaymentAmount(new BigDecimal("0.00"));
        request.setPaymentFrequency("");
        request.setPaymentDay(32);
        request.setBankAccountId(null);

        Map<String, List<String>> violations = violationsFor(request);

        assertThat(violations.keySet()).containsExactlyInAnyOrder(
                "annuityId", "clientId", "paymentAmount",
                "paymentFrequency", "paymentDay", "bankAccountId");

        assertThat(violations.get("annuityId")).containsExactly("Annuity ID is required");
        assertThat(violations.get("clientId")).containsExactly("Client ID is required");
        assertThat(violations.get("paymentAmount"))
                .containsExactly("Payment amount must be greater than zero");
        assertThat(violations.get("paymentFrequency"))
                .containsExactly("Payment frequency is required");
        assertThat(violations.get("paymentDay"))
                .containsExactly("Payment day cannot exceed 31");
        assertThat(violations.get("bankAccountId"))
                .containsExactly("Bank account ID is required");

        // Individual rules.
        assertThat(violationsFor(requestWithAmount(null)).get("paymentAmount"))
                .containsExactly("Payment amount is required");

        assertThat(violationsFor(requestWithAmount(new BigDecimal("-5.00")))
                .get("paymentAmount"))
                .containsExactly("Payment amount must be greater than zero");

        assertThat(violationsFor(requestWithAmount(new BigDecimal("10.123")))
                .get("paymentAmount"))
                .containsExactly("Payment amount must have no more than 2 decimal places");

        assertThat(violationsFor(requestWithDay(null)).get("paymentDay"))
                .containsExactly("Payment day is required");

        assertThat(violationsFor(requestWithDay(0)).get("paymentDay"))
                .containsExactly("Payment day must be at least 1");

        // Boundary values that must be accepted.
        assertThat(validator.validate(requestWithAmount(new BigDecimal("0.01")))).isEmpty();
        assertThat(validator.validate(requestWithDay(1))).isEmpty();
        assertThat(validator.validate(requestWithDay(31))).isEmpty();

        // Nothing is persisted by validation.
        verify(instructionRepository, never()).save(any(PaymentInstruction.class));
    }

    // ------------------------------------------------------------------
    // 3. Idempotency
    // ------------------------------------------------------------------

    @Test
    void shouldReturnExistingInstructionForDuplicateIdempotencyKey() {

        PaymentInstruction existing = new PaymentInstruction();
        existing.setInstructionId(UUID.randomUUID());
        existing.setAnnuityId("ANN-100245");
        existing.setClientId("C-78456");
        existing.setPaymentAmount(new BigDecimal("1500.00"));
        existing.setPaymentFrequency("MONTHLY");
        existing.setPaymentDay(25);
        existing.setBankAccountId("BA-4600");
        existing.setIdempotencyKey("KEY-DUP-1");
        existing.setSourceSystem(SOURCE_SYSTEM);
        existing.setPaymentReference("PAY-existing");
        existing.setPaymentStatus("PENDING");
        existing.setCreatedAt(LocalDateTime.now());

        when(instructionRepository.findBySourceSystemAndIdempotencyKey(
                SOURCE_SYSTEM, "KEY-DUP-1")).thenReturn(Optional.of(existing));

        // Same request; the amount differs only in scale (1500.0 vs 1500.00).
        PaymentInstructionRequest request = validRequest();
        request.setPaymentAmount(new BigDecimal("1500.0"));

        PaymentInstructionResponse response =
                paymentInstructionService().createPaymentInstruction(
                        request, "KEY-DUP-1", SOURCE_SYSTEM);

        assertThat(response.getInstructionId()).isEqualTo(existing.getInstructionId());
        assertThat(response.getPaymentReference()).isEqualTo("PAY-existing");
        assertThat(response.getMessage()).isEqualTo("Payment instruction already exists.");

        // No new instruction, history row or outbox event.
        verify(instructionRepository, never()).save(any(PaymentInstruction.class));
        verify(historyRepository, never()).save(any(PaymentStatusHistory.class));
        verify(outboxEventRepository, never()).save(any(OutboxEvent.class));
    }

    // ------------------------------------------------------------------
    // 4. Successful payment
    // ------------------------------------------------------------------

    @Test
    void shouldCompleteSuccessfulPayment() {

        PaymentInstruction instruction = givenProcessingInstruction();
        PaymentExecutionService executionService =
                paymentExecutionService("SUCCESS");

        PaymentAttempt attempt =
                executionService.executePayment(instruction.getInstructionId());

        assertThat(attempt.getAttemptNumber()).isEqualTo(1);
        assertThat(attempt.getRequestReference()).startsWith("ATT-");
        assertThat(attempt.getRequestStatus()).isEqualTo("COMPLETED");
        assertThat(attempt.getResponseStatus()).isEqualTo("ACCEPTED");
        assertThat(attempt.getHostReference()).startsWith("HOST-");
        assertThat(attempt.getErrorCode()).isNull();
        assertThat(attempt.getErrorDescription()).isNull();
        assertThat(attempt.getSubmittedAt()).isNotNull();
        assertThat(attempt.getCompletedAt()).isNotNull();

        assertThat(instruction.getPaymentStatus()).isEqualTo("COMPLETED");

        assertThat(savedHistory)
                .extracting(
                        PaymentStatusHistory::getPreviousStatus,
                        PaymentStatusHistory::getNewStatus,
                        PaymentStatusHistory::getCorrelationId)
                .containsExactly(tuple(
                        "PROCESSING", "COMPLETED", attempt.getRequestReference()));

        verify(mockHost, times(1)).submitPayment(attempt.getRequestReference());
    }

    // ------------------------------------------------------------------
    // 5. Rejected payment
    // ------------------------------------------------------------------

    @Test
    void shouldMarkRejectedPaymentAsFailed() {

        PaymentInstruction instruction = givenProcessingInstruction();
        PaymentExecutionService executionService =
                paymentExecutionService("REJECTED");

        PaymentAttempt attempt =
                executionService.executePayment(instruction.getInstructionId());

        assertThat(attempt.getRequestStatus()).isEqualTo("FAILED");
        assertThat(attempt.getResponseStatus()).isEqualTo("REJECTED");
        assertThat(attempt.getHostReference()).startsWith("HOST-");
        assertThat(attempt.getErrorCode()).isEqualTo("PAYMENT_REJECTED");
        assertThat(attempt.getErrorDescription())
                .isEqualTo("Payment was rejected by the host");
        assertThat(attempt.getCompletedAt()).isNotNull();

        assertThat(instruction.getPaymentStatus()).isEqualTo("FAILED");

        assertThat(savedHistory)
                .extracting(
                        PaymentStatusHistory::getPreviousStatus,
                        PaymentStatusHistory::getNewStatus)
                .containsExactly(tuple("PROCESSING", "FAILED"));

        // A rejection is final: no extra attempt was made.
        assertThat(attempts).hasSize(1);
        verify(mockHost, times(1)).submitPayment(attempt.getRequestReference());
    }

    // ------------------------------------------------------------------
    // 6. Timeout and reconciliation
    // ------------------------------------------------------------------

    @Test
    void shouldReconcileTimeoutWithoutCreatingDuplicatePayment() {

        PaymentInstruction instruction = givenProcessingInstruction();
        UUID instructionId = instruction.getInstructionId();

        // The host processes the payment, but the response is lost.
        PaymentExecutionService executionService =
                paymentExecutionService("TIMEOUT_AFTER_PROCESSING");

        PaymentAttempt attempt = executionService.executePayment(instructionId);
        String requestReference = attempt.getRequestReference();

        // The outcome is uncertain, not failed.
        assertThat(instruction.getPaymentStatus()).isEqualTo("RECONCILIATION_PENDING");
        assertThat(attempt.getRequestStatus()).isEqualTo("RECONCILIATION_PENDING");
        assertThat(attempt.getResponseStatus()).isEqualTo("TIMEOUT");
        assertThat(attempts).hasSize(1);

        // Reconcile using the original request reference.
        PaymentInstructionResponse response =
                executionService.reconcilePayment(instructionId);

        assertThat(response.getPaymentStatus()).isEqualTo("COMPLETED");
        assertThat(response.getMessage())
                .isEqualTo("Payment reconciliation completed. Host status: ACCEPTED");

        assertThat(instruction.getPaymentStatus()).isEqualTo("COMPLETED");
        assertThat(attempt.getRequestStatus()).isEqualTo("COMPLETED");
        assertThat(attempt.getResponseStatus()).isEqualTo("ACCEPTED");
        assertThat(attempt.getHostReference()).startsWith("HOST-");
        assertThat(attempt.getErrorCode()).isNull();
        assertThat(attempt.getErrorDescription()).isNull();

        // No duplicate payment: still one attempt, and the host was asked to
        // process the payment exactly once. Reconciliation only looked it up.
        assertThat(attempts).hasSize(1);
        assertThat(attempt.getRequestReference()).isEqualTo(requestReference);
        verify(mockHost, times(1)).submitPayment(any(String.class));
        verify(mockHost, times(1)).findPaymentStatus(requestReference);

        assertThat(savedHistory)
                .extracting(
                        PaymentStatusHistory::getPreviousStatus,
                        PaymentStatusHistory::getNewStatus)
                .containsExactly(
                        tuple("PROCESSING", "RECONCILIATION_PENDING"),
                        tuple("RECONCILIATION_PENDING", "COMPLETED"));

        // Reconciling again is safe and changes nothing.
        PaymentInstructionResponse repeat =
                executionService.reconcilePayment(instructionId);

        assertThat(repeat.getPaymentStatus()).isEqualTo("COMPLETED");
        assertThat(repeat.getMessage())
                .isEqualTo("Payment instruction has already been completed.");
        assertThat(attempts).hasSize(1);
        assertThat(savedHistory).hasSize(2);
        verify(mockHost, times(1)).submitPayment(any(String.class));
        verify(mockHost, times(1)).findPaymentStatus(requestReference);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private PaymentInstructionServiceImpl paymentInstructionService() {
        return new PaymentInstructionServiceImpl(
                instructionRepository,
                historyRepository,
                outboxEventRepository,
                objectMapper);
    }

    /**
     * Builds the execution service around the real MockPaymentService,
     * configured with the given host outcome.
     */
    private PaymentExecutionService paymentExecutionService(String hostOutcome) {

        MockPaymentService realHost = new MockPaymentService();
        ReflectionTestUtils.setField(realHost, "configuredOutcome", hostOutcome);

        // A spy lets the tests count calls to the host.
        mockHost = spy(realHost);

        return new PaymentExecutionService(
                attemptRepository,
                instructionRepository,
                historyRepository,
                mockHost,
                transactionManager);
    }

    private PaymentInstruction givenProcessingInstruction() {

        PaymentInstruction instruction = new PaymentInstruction();
        instruction.setInstructionId(UUID.randomUUID());
        instruction.setAnnuityId("ANN-100245");
        instruction.setClientId("C-78456");
        instruction.setPaymentAmount(new BigDecimal("1500.00"));
        instruction.setPaymentFrequency("MONTHLY");
        instruction.setPaymentDay(25);
        instruction.setBankAccountId("BA-4600");
        instruction.setIdempotencyKey("KEY-EXEC-1");
        instruction.setSourceSystem(SOURCE_SYSTEM);
        instruction.setPaymentReference("PAY-" + UUID.randomUUID());
        instruction.setPaymentStatus("PROCESSING");
        instruction.setCreatedAt(LocalDateTime.now());

        when(instructionRepository.findById(instruction.getInstructionId()))
                .thenReturn(Optional.of(instruction));

        return instruction;
    }

    private PaymentInstructionRequest validRequest() {

        PaymentInstructionRequest request = new PaymentInstructionRequest();
        request.setAnnuityId("ANN-100245");
        request.setClientId("C-78456");
        request.setPaymentAmount(new BigDecimal("1500.00"));
        request.setPaymentFrequency("MONTHLY");
        request.setPaymentDay(25);
        request.setBankAccountId("BA-4600");

        return request;
    }

    private PaymentInstructionRequest requestWithAmount(BigDecimal amount) {
        PaymentInstructionRequest request = validRequest();
        request.setPaymentAmount(amount);
        return request;
    }

    private PaymentInstructionRequest requestWithDay(Integer day) {
        PaymentInstructionRequest request = validRequest();
        request.setPaymentDay(day);
        return request;
    }

    /** Violation messages grouped by the name of the invalid field. */
    private Map<String, List<String>> violationsFor(PaymentInstructionRequest request) {

        return validator.validate(request).stream()
                .collect(Collectors.groupingBy(
                        violation -> violation.getPropertyPath().toString(),
                        Collectors.mapping(
                                ConstraintViolation::getMessage,
                                Collectors.toList())));
    }
}
