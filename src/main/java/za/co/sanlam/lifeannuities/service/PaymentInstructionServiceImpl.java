package za.co.sanlam.lifeannuities.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import za.co.sanlam.lifeannuities.domain.EventType;
import za.co.sanlam.lifeannuities.domain.OutboxStatus;
import za.co.sanlam.lifeannuities.domain.PaymentStatus;
import za.co.sanlam.lifeannuities.dto.event.PaymentInstructionCreatedEvent;
import za.co.sanlam.lifeannuities.dto.request.PaymentInstructionRequest;
import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;
import za.co.sanlam.lifeannuities.entity.OutboxEvent;
import za.co.sanlam.lifeannuities.entity.PaymentInstruction;
import za.co.sanlam.lifeannuities.entity.PaymentStatusHistory;
import za.co.sanlam.lifeannuities.mapper.PaymentInstructionMapper;
import za.co.sanlam.lifeannuities.repository.OutboxEventRepository;
import za.co.sanlam.lifeannuities.repository.PaymentInstructionRepository;
import za.co.sanlam.lifeannuities.repository.PaymentStatusHistoryRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Creates and reads payment instructions.
 *
 * Logging rule for this class: we log IDs and statuses only. We never log
 * client IDs, bank account IDs or amounts, because they are private.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentInstructionServiceImpl implements PaymentInstructionService {

    private final PaymentInstructionRepository paymentInstructionRepository;
    private final PaymentStatusHistoryRepository paymentStatusHistoryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    /**
     * Saves the instruction, its first status history row and its outbox event.
     * All three are saved in one database transaction: either all are saved
     * or none are.
     */
    @Override
    @Transactional
    public PaymentInstructionResponse createPaymentInstruction(
            PaymentInstructionRequest request,
            String idempotencyKey,
            String sourceSystem) {

        log.info("Create payment instruction request received. sourceSystem={}, idempotencyKey={}",
                sourceSystem, idempotencyKey);

        // Step 1: Check if this request was sent before.
        var existingInstruction = paymentInstructionRepository
                .findBySourceSystemAndIdempotencyKey(sourceSystem, idempotencyKey);

        // Step 2: If it was, return the old instruction (or reject a changed request).
        if (existingInstruction.isPresent()) {
            return handleExistingInstruction(existingInstruction.get(), request,
                    idempotencyKey, sourceSystem);
        }

        // Step 3: This is a new request, so create and save the instruction.
        PaymentInstruction instruction = newInstruction(request, idempotencyKey, sourceSystem);
        PaymentInstruction savedInstruction = paymentInstructionRepository.save(instruction);

        // Step 4: Record the first status and the event that starts processing.
        recordPaymentStatus(savedInstruction, null, PaymentStatus.PENDING,
                "Payment instruction created successfully");
        createOutboxEvent(savedInstruction);

        log.info("Payment instruction {} created. paymentReference={}, status={}",
                savedInstruction.getInstructionId(),
                savedInstruction.getPaymentReference(),
                savedInstruction.getPaymentStatus());

        return PaymentInstructionMapper.toResponse(
                savedInstruction, "Payment instruction accepted successfully.");
    }

    @Override
    @Transactional(readOnly = true)
    public PaymentInstructionResponse getPaymentInstruction(UUID instructionId) {

        PaymentInstruction instruction = paymentInstructionRepository.findById(instructionId)
                .orElseThrow(() -> {
                    log.warn("Payment instruction {} was not found", instructionId);
                    return new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Payment instruction not found: " + instructionId
                    );
                });

        return PaymentInstructionMapper.toResponse(
                instruction, "Payment instruction retrieved successfully.");
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaymentInstructionResponse> getPaymentInstructionsByAnnuityId(String annuityId) {

        // Newest first. An annuity with no instructions returns an empty list.
        List<PaymentInstructionResponse> responses = paymentInstructionRepository
                .findByAnnuityIdOrderByCreatedAtDesc(annuityId)
                .stream()
                .map(instruction -> PaymentInstructionMapper.toResponse(
                        instruction, "Payment instruction retrieved successfully."))
                .toList();

        log.debug("Found {} payment instruction(s) for an annuity", responses.size());

        return responses;
    }

    /**
     * The idempotency key was used before.
     * Same request: return the old instruction. Different request: reject it.
     */
    private PaymentInstructionResponse handleExistingInstruction(
            PaymentInstruction existing,
            PaymentInstructionRequest request,
            String idempotencyKey,
            String sourceSystem) {

        if (!sameRequest(existing, request)) {
            log.warn("Idempotency key was reused with a different request. "
                            + "sourceSystem={}, idempotencyKey={}, instructionId={}",
                    sourceSystem, idempotencyKey, existing.getInstructionId());

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency key already exists with a different request"
            );
        }

        log.info("Duplicate request. Returning existing payment instruction {}",
                existing.getInstructionId());

        return PaymentInstructionMapper.toResponse(
                existing, "Payment instruction already exists.");
    }

    /** Builds a new instruction in PENDING status, with a new payment reference. */
    private PaymentInstruction newInstruction(
            PaymentInstructionRequest request,
            String idempotencyKey,
            String sourceSystem) {

        PaymentInstruction instruction = new PaymentInstruction();

        instruction.setAnnuityId(request.getAnnuityId());
        instruction.setClientId(request.getClientId());
        instruction.setPaymentAmount(request.getPaymentAmount());
        instruction.setPaymentFrequency(request.getPaymentFrequency());
        instruction.setPaymentDay(request.getPaymentDay());
        instruction.setBankAccountId(request.getBankAccountId());

        // The source system and key together identify the request (idempotency).
        instruction.setIdempotencyKey(idempotencyKey);
        instruction.setSourceSystem(sourceSystem);

        instruction.setPaymentReference("PAY-" + UUID.randomUUID());
        instruction.setPaymentStatus(PaymentStatus.PENDING);

        return instruction;
    }

    /** Adds a row to the status history so we can see every status change later. */
    private void recordPaymentStatus(
            PaymentInstruction instruction,
            String previousStatus,
            String newStatus,
            String reason) {

        PaymentStatusHistory history = new PaymentStatusHistory();

        history.setPaymentInstruction(instruction);
        history.setPreviousStatus(previousStatus);
        history.setNewStatus(newStatus);
        history.setChangeReason(reason);

        paymentStatusHistoryRepository.save(history);
    }

    /**
     * Saves an event in the outbox table. A separate publisher sends it to
     * RabbitMQ later. Because the event is saved in the same transaction as
     * the instruction, we never lose the event if RabbitMQ is down.
     */
    private void createOutboxEvent(PaymentInstruction paymentInstruction) {

        // We choose the event ID now, so the same ID can go inside the message.
        // The payload column cannot be empty, so the row must be complete
        // before it is saved.
        UUID eventId = UUID.randomUUID();

        OutboxEvent outboxEvent = new OutboxEvent();

        outboxEvent.setEventId(eventId);
        outboxEvent.setAggregateId(paymentInstruction.getInstructionId());
        outboxEvent.setEventType(EventType.PAYMENT_INSTRUCTION_CREATED);
        outboxEvent.setPublishStatus(OutboxStatus.PENDING);
        outboxEvent.setRetryCount(0);

        // This is the message that other parts of the system will receive.
        PaymentInstructionCreatedEvent event =
                PaymentInstructionCreatedEvent.builder()
                        .eventId(eventId)
                        .eventType(outboxEvent.getEventType())
                        .instructionId(paymentInstruction.getInstructionId())
                        .annuityId(paymentInstruction.getAnnuityId())
                        .clientId(paymentInstruction.getClientId())
                        .paymentAmount(paymentInstruction.getPaymentAmount())
                        .paymentFrequency(paymentInstruction.getPaymentFrequency())
                        .paymentDay(paymentInstruction.getPaymentDay())
                        .bankAccountId(paymentInstruction.getBankAccountId())
                        .paymentReference(paymentInstruction.getPaymentReference())
                        .occurredAt(LocalDateTime.now())
                        .build();

        // Turn the message into JSON text for the outbox table.
        try {
            outboxEvent.setPayload(objectMapper.writeValueAsString(event));
        } catch (JacksonException exception) {
            throw new IllegalStateException(
                    "Failed to serialize payment instruction event", exception);
        }

        outboxEventRepository.save(outboxEvent);

        log.debug("Outbox event {} saved for payment instruction {}",
                eventId, paymentInstruction.getInstructionId());
    }

    /**
     * Checks if a new request has the same business details as a saved
     * instruction. Amounts are compared by value, so 1500.0 equals 1500.00.
     */
    private boolean sameRequest(PaymentInstruction existing, PaymentInstructionRequest request) {

        return existing.getAnnuityId().equals(request.getAnnuityId())
                && existing.getClientId().equals(request.getClientId())
                && existing.getPaymentAmount().compareTo(request.getPaymentAmount()) == 0
                && existing.getPaymentFrequency().equals(request.getPaymentFrequency())
                && existing.getPaymentDay().equals(request.getPaymentDay())
                && existing.getBankAccountId().equals(request.getBankAccountId());
    }
}
