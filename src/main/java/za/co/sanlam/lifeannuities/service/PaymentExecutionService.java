package za.co.sanlam.lifeannuities.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import za.co.sanlam.lifeannuities.domain.PaymentStatus;
import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;
import za.co.sanlam.lifeannuities.entity.PaymentAttempt;
import za.co.sanlam.lifeannuities.entity.PaymentInstruction;
import za.co.sanlam.lifeannuities.entity.PaymentStatusHistory;
import za.co.sanlam.lifeannuities.mapper.PaymentInstructionMapper;
import za.co.sanlam.lifeannuities.repository.PaymentAttemptRepository;
import za.co.sanlam.lifeannuities.repository.PaymentInstructionRepository;
import za.co.sanlam.lifeannuities.repository.PaymentStatusHistoryRepository;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Sends payments to the payment host and handles the answer.
 *
 * Why there are several short database transactions:
 * we must never keep a database transaction open while we wait for the
 * external host. So the work is split in three steps:
 * <ol>
 *   <li>Save the payment attempt and commit it (before we contact the host).</li>
 *   <li>Call the host (no database transaction is open).</li>
 *   <li>Save the host answer and the new status.</li>
 * </ol>
 * If the app stops after step 1, the attempt is still saved, so we have a
 * record of a payment the host may have received.
 *
 * Logging rule for this class: we log IDs, references and statuses only.
 * We never log client IDs, bank account IDs or amounts, because they are private.
 */
@Slf4j
@Service
public class PaymentExecutionService {

    private final PaymentAttemptRepository paymentAttemptRepository;
    private final PaymentInstructionRepository paymentInstructionRepository;
    private final PaymentStatusHistoryRepository paymentStatusHistoryRepository;
    private final MockPaymentService mockPaymentService;
    private final TransactionTemplate transactionTemplate;

    public PaymentExecutionService(
            PaymentAttemptRepository paymentAttemptRepository,
            PaymentInstructionRepository paymentInstructionRepository,
            PaymentStatusHistoryRepository paymentStatusHistoryRepository,
            MockPaymentService mockPaymentService,
            PlatformTransactionManager transactionManager) {

        this.paymentAttemptRepository = paymentAttemptRepository;
        this.paymentInstructionRepository = paymentInstructionRepository;
        this.paymentStatusHistoryRepository = paymentStatusHistoryRepository;
        this.mockPaymentService = mockPaymentService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------
    // Execute a payment
    // ------------------------------------------------------------------

    /**
     * Sends the payment of an instruction to the host and saves the result.
     * The instruction must be in PROCESSING status.
     *
     * @return the payment attempt, updated with the host answer
     */
    public PaymentAttempt executePayment(UUID instructionId) {

        // Step 1: Save the attempt and commit it, before we contact the host.
        PaymentAttempt attempt = createAndCommitAttempt(instructionId);

        log.info("Payment attempt {} committed for instruction {}. requestReference={}",
                attempt.getAttemptNumber(), instructionId, attempt.getRequestReference());

        // Step 2: Call the host. No database transaction is open here.
        MockPaymentService.MockPaymentResult hostResponse = submitToHost(attempt);

        // Step 3: Save the host answer and update the status.
        return saveHostResponse(instructionId, attempt.getAttemptId(), hostResponse);
    }

    /**
     * Step 1. Creates the next attempt for the instruction and commits it.
     */
    private PaymentAttempt createAndCommitAttempt(UUID instructionId) {

        PaymentAttempt attempt = transactionTemplate.execute(transaction -> {

            PaymentInstruction instruction = paymentInstructionRepository
                    .findById(instructionId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Payment instruction not found: " + instructionId
                    ));

            // Only an instruction that is being processed may be paid.
            if (!PaymentStatus.PROCESSING.equals(instruction.getPaymentStatus())) {
                throw new IllegalStateException(
                        "Payment instruction must be PROCESSING before execution"
                );
            }

            PaymentAttempt newAttempt = createPaymentAttempt(instruction);

            // Remember when we sent the request to the host.
            newAttempt.setSubmittedAt(LocalDateTime.now());

            return paymentAttemptRepository.save(newAttempt);
        });

        if (attempt == null) {
            throw new IllegalStateException("Could not create payment attempt");
        }

        return attempt;
    }

    /**
     * Builds and saves a new attempt. The attempt number is one more than the
     * last attempt of this instruction. Every attempt gets its own unique
     * request reference, which we send to the host.
     */
    private PaymentAttempt createPaymentAttempt(PaymentInstruction instruction) {

        int nextAttemptNumber = paymentAttemptRepository
                .findTopByPaymentInstructionInstructionIdOrderByAttemptNumberDesc(
                        instruction.getInstructionId()
                )
                .map(PaymentAttempt::getAttemptNumber)
                .orElse(0) + 1;

        PaymentAttempt attempt = new PaymentAttempt();

        attempt.setPaymentInstruction(instruction);
        attempt.setAttemptNumber(nextAttemptNumber);
        attempt.setRequestReference("ATT-" + UUID.randomUUID());
        attempt.setRequestStatus(PaymentStatus.PENDING);

        return paymentAttemptRepository.save(attempt);
    }

    /**
     * Step 2. Sends the payment to the host.
     *
     * If the call fails in an unexpected way, we do NOT treat the payment as
     * failed. The host may have processed it, so we say the outcome is
     * UNKNOWN. It will then be checked later by reconciliation.
     */
    private MockPaymentService.MockPaymentResult submitToHost(PaymentAttempt attempt) {

        try {
            return mockPaymentService.submitPayment(attempt.getRequestReference());

        } catch (RuntimeException exception) {

            log.error("Payment host call failed. The outcome is unknown. requestReference={}",
                    attempt.getRequestReference(), exception);

            return new MockPaymentService.MockPaymentResult(
                    MockPaymentService.UNKNOWN,
                    null,
                    "HOST_COMMUNICATION_ERROR",
                    "Unable to establish payment outcome"
            );
        }
    }

    /**
     * Step 3. Saves the host answer on the attempt, updates the status of
     * the instruction and adds a status history row.
     */
    private PaymentAttempt saveHostResponse(
            UUID instructionId,
            UUID attemptId,
            MockPaymentService.MockPaymentResult hostResponse) {

        PaymentAttempt updatedAttempt = transactionTemplate.execute(transaction -> {

            PaymentAttempt attempt = paymentAttemptRepository
                    .findById(attemptId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Payment attempt not found: " + attemptId
                    ));

            PaymentInstruction instruction = paymentInstructionRepository
                    .findById(instructionId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Payment instruction not found: " + instructionId
                    ));

            String previousStatus = instruction.getPaymentStatus();

            attempt.setHostReference(hostResponse.hostReference());
            attempt.setResponseStatus(hostResponse.status());
            attempt.setCompletedAt(LocalDateTime.now());

            // Decide the new status from the host answer.
            String newStatus = applyHostOutcome(attempt, hostResponse);

            paymentAttemptRepository.save(attempt);

            instruction.setPaymentStatus(newStatus);
            paymentInstructionRepository.save(instruction);

            recordStatusHistory(
                    instruction,
                    previousStatus,
                    newStatus,
                    hostResponse.responseDescription(),
                    attempt.getRequestReference()
            );

            log.info("Payment instruction {} changed from {} to {}. hostStatus={}, requestReference={}",
                    instructionId, previousStatus, newStatus,
                    hostResponse.status(), attempt.getRequestReference());

            return attempt;
        });

        if (updatedAttempt == null) {
            throw new IllegalStateException("Could not persist payment host response");
        }

        return updatedAttempt;
    }

    /**
     * Works out the new status from the host answer, and stores the error
     * details on the attempt.
     *
     * <ul>
     *   <li>ACCEPTED: the payment is COMPLETED.</li>
     *   <li>REJECTED or TEMPORARY_FAILURE: the payment is FAILED.</li>
     *   <li>TIMEOUT or UNKNOWN: we do not know if the payment happened, so it
     *       goes to RECONCILIATION_PENDING. We never retry blindly.</li>
     *   <li>Anything else is also treated as unknown and kept for checking.</li>
     * </ul>
     *
     * @return the new status. The attempt gets the same status.
     */
    private String applyHostOutcome(
            PaymentAttempt attempt,
            MockPaymentService.MockPaymentResult hostResponse) {

        String newStatus;

        switch (hostResponse.status()) {

            case MockPaymentService.ACCEPTED -> {
                newStatus = PaymentStatus.COMPLETED;
                // A successful payment has no error to store.
                attempt.setErrorCode(null);
                attempt.setErrorDescription(null);
            }

            case MockPaymentService.REJECTED, MockPaymentService.TEMPORARY_FAILURE -> {
                newStatus = PaymentStatus.FAILED;
                copyHostError(attempt, hostResponse);
            }

            case MockPaymentService.TIMEOUT, MockPaymentService.UNKNOWN -> {
                newStatus = PaymentStatus.RECONCILIATION_PENDING;
                copyHostError(attempt, hostResponse);
            }

            default -> {
                // The host sent a status we do not know. Keep the attempt for checking.
                newStatus = PaymentStatus.RECONCILIATION_PENDING;
                attempt.setErrorCode("UNSUPPORTED_HOST_RESPONSE");
                attempt.setErrorDescription(
                        "Unexpected host response: " + hostResponse.status()
                );
            }
        }

        attempt.setRequestStatus(newStatus);

        return newStatus;
    }

    /** Copies the host's response code and description onto the attempt. */
    private void copyHostError(
            PaymentAttempt attempt,
            MockPaymentService.MockPaymentResult hostResponse) {

        attempt.setErrorCode(hostResponse.responseCode());
        attempt.setErrorDescription(hostResponse.responseDescription());
    }

    // ------------------------------------------------------------------
    // Reconcile an uncertain payment
    // ------------------------------------------------------------------

    /**
     * Finds out what really happened to a payment whose outcome was unknown.
     *
     * It asks the host about the ORIGINAL request reference. It never sends
     * the payment again and never creates a new attempt, so it cannot cause
     * a duplicate payment.
     *
     * @return the instruction. If the host cannot give a clear answer, the
     *         instruction stays in RECONCILIATION_PENDING.
     */
    public PaymentInstructionResponse reconcilePayment(UUID instructionId) {

        log.info("Reconciliation requested for payment instruction {}", instructionId);

        // Step 1: Check the instruction and find the attempt we must check.
        ReconciliationContext context = loadReconciliationContext(instructionId);

        // Reconciling a payment that is already completed is safe. Do nothing.
        if (context.alreadyCompleted()) {
            log.info("Payment instruction {} is already completed. Nothing to reconcile.",
                    instructionId);

            return loadInstructionResponse(
                    instructionId,
                    "Payment instruction has already been completed."
            );
        }

        log.info("Reconciling payment instruction {} using original request reference {}",
                instructionId, context.requestReference());

        // Step 2: Ask the host about the original request. No new payment.
        var hostResult = mockPaymentService.findPaymentStatus(context.requestReference());

        // The host has no record. We still do not know, so change nothing.
        if (hostResult.isEmpty()) {

            log.warn("The host has no record for request reference {}. "
                            + "Instruction {} stays in {}.",
                    context.requestReference(), instructionId,
                    PaymentStatus.RECONCILIATION_PENDING);

            return loadInstructionResponse(
                    instructionId,
                    "Payment outcome is still unknown. Reconciliation remains pending."
            );
        }

        MockPaymentService.MockPaymentResult result = hostResult.get();

        // Only a clear answer (accepted or rejected) may close the case.
        if (!MockPaymentService.ACCEPTED.equals(result.status())
                && !MockPaymentService.REJECTED.equals(result.status())) {

            log.warn("The host gave no clear answer ({}) for request reference {}. "
                            + "Instruction {} stays in {}.",
                    result.status(), context.requestReference(), instructionId,
                    PaymentStatus.RECONCILIATION_PENDING);

            return loadInstructionResponse(
                    instructionId,
                    "Host has not returned a definitive payment outcome. Reconciliation remains pending."
            );
        }

        // Step 3: Save the confirmed result.
        return saveReconciliationResult(instructionId, context, result);
    }

    /**
     * Checks that the instruction is waiting for reconciliation and finds
     * its latest attempt.
     */
    private ReconciliationContext loadReconciliationContext(UUID instructionId) {

        ReconciliationContext context = transactionTemplate.execute(transaction -> {

            PaymentInstruction instruction = paymentInstructionRepository
                    .findById(instructionId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Payment instruction not found: " + instructionId
                    ));

            // Already completed: nothing more to do.
            if (PaymentStatus.COMPLETED.equals(instruction.getPaymentStatus())) {
                return new ReconciliationContext(null, null, true);
            }

            if (!PaymentStatus.RECONCILIATION_PENDING.equals(instruction.getPaymentStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Payment instruction is not awaiting reconciliation"
                );
            }

            PaymentAttempt attempt = paymentAttemptRepository
                    .findTopByPaymentInstructionInstructionIdOrderByAttemptNumberDesc(
                            instructionId
                    )
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "No payment attempt is available for reconciliation"
                    ));

            if (!PaymentStatus.RECONCILIATION_PENDING.equals(attempt.getRequestStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Latest payment attempt is not awaiting reconciliation"
                );
            }

            return new ReconciliationContext(
                    attempt.getAttemptId(),
                    attempt.getRequestReference(),
                    false
            );
        });

        if (context == null) {
            throw new IllegalStateException("Could not prepare payment reconciliation");
        }

        return context;
    }

    /**
     * Saves the clear answer from the host on the ORIGINAL attempt, and
     * updates the instruction (COMPLETED if accepted, FAILED if rejected).
     */
    private PaymentInstructionResponse saveReconciliationResult(
            UUID instructionId,
            ReconciliationContext context,
            MockPaymentService.MockPaymentResult result) {

        PaymentInstructionResponse response = transactionTemplate.execute(transaction -> {

            PaymentInstruction instruction = paymentInstructionRepository
                    .findById(instructionId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Payment instruction not found: " + instructionId
                    ));

            // Another request may have finished the job while we asked the host.
            if (PaymentStatus.COMPLETED.equals(instruction.getPaymentStatus())) {
                return PaymentInstructionMapper.toResponse(
                        instruction,
                        "Payment instruction has already been completed."
                );
            }

            if (!PaymentStatus.RECONCILIATION_PENDING.equals(instruction.getPaymentStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Payment instruction status changed during reconciliation"
                );
            }

            PaymentAttempt attempt = paymentAttemptRepository
                    .findById(context.attemptId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Payment attempt not found: " + context.attemptId()
                    ));

            // Safety check: make sure this is the attempt we asked the host about.
            if (!context.requestReference().equals(attempt.getRequestReference())) {
                throw new IllegalStateException(
                        "Payment attempt reference does not match reconciliation request"
                );
            }

            String previousStatus = instruction.getPaymentStatus();
            String newStatus;

            attempt.setHostReference(result.hostReference());
            attempt.setResponseStatus(result.status());
            attempt.setCompletedAt(LocalDateTime.now());

            if (MockPaymentService.ACCEPTED.equals(result.status())) {
                newStatus = PaymentStatus.COMPLETED;
                attempt.setErrorCode(null);
                attempt.setErrorDescription(null);
            } else {
                newStatus = PaymentStatus.FAILED;
                copyHostError(attempt, result);
            }

            attempt.setRequestStatus(newStatus);
            paymentAttemptRepository.save(attempt);

            instruction.setPaymentStatus(newStatus);
            paymentInstructionRepository.save(instruction);

            recordStatusHistory(
                    instruction,
                    previousStatus,
                    newStatus,
                    "Payment outcome confirmed through host reconciliation: "
                            + result.responseDescription(),
                    attempt.getRequestReference()
            );

            log.info("Reconciliation finished. Payment instruction {} changed from {} to {}. "
                            + "hostStatus={}, requestReference={}",
                    instructionId, previousStatus, newStatus,
                    result.status(), attempt.getRequestReference());

            return PaymentInstructionMapper.toResponse(
                    instruction,
                    "Payment reconciliation completed. Host status: " + result.status()
            );
        });

        if (response == null) {
            throw new IllegalStateException("Could not persist reconciliation result");
        }

        return response;
    }

    /** Reads the instruction as a response, without changing anything. */
    private PaymentInstructionResponse loadInstructionResponse(
            UUID instructionId,
            String message) {

        PaymentInstructionResponse response = transactionTemplate.execute(transaction -> {

            PaymentInstruction instruction = paymentInstructionRepository
                    .findById(instructionId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Payment instruction not found: " + instructionId
                    ));

            return PaymentInstructionMapper.toResponse(instruction, message);
        });

        if (response == null) {
            throw new IllegalStateException("Could not retrieve payment instruction response");
        }

        return response;
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    /**
     * Adds a row to the status history. Nothing is written if the status did
     * not change.
     *
     * @param correlationId a reference that links the change to its cause
     *                      (here: the request reference of the attempt)
     */
    private void recordStatusHistory(
            PaymentInstruction instruction,
            String previousStatus,
            String newStatus,
            String reason,
            String correlationId) {

        if (Objects.equals(previousStatus, newStatus)) {
            return;
        }

        PaymentStatusHistory history = new PaymentStatusHistory();

        history.setPaymentInstruction(instruction);
        history.setPreviousStatus(previousStatus);
        history.setNewStatus(newStatus);
        history.setChangeReason(reason);
        history.setCorrelationId(correlationId);

        paymentStatusHistoryRepository.save(history);
    }

    /**
     * What step 1 of reconciliation found.
     *
     * @param attemptId        the attempt to check (empty if already completed)
     * @param requestReference the original request reference we ask the host about
     * @param alreadyCompleted true if the payment is already completed
     */
    private record ReconciliationContext(
            UUID attemptId,
            String requestReference,
            boolean alreadyCompleted) {
    }
}
