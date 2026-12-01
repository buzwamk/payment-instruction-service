package za.co.sanlam.lifeannuities.service;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

import za.co.sanlam.lifeannuities.domain.EventType;
import za.co.sanlam.lifeannuities.domain.PaymentStatus;
import za.co.sanlam.lifeannuities.dto.event.PaymentInstructionCreatedEvent;
import za.co.sanlam.lifeannuities.entity.PaymentInstruction;
import za.co.sanlam.lifeannuities.entity.PaymentStatusHistory;
import za.co.sanlam.lifeannuities.repository.PaymentInstructionRepository;
import za.co.sanlam.lifeannuities.repository.PaymentStatusHistoryRepository;
import za.co.sanlam.lifeannuities.repository.ProcessedEventRepository;

/**
 * Handles a "payment instruction created" event in two parts:
 * <ol>
 *   <li>Save that the event was received and move the instruction to
 *       PROCESSING. This is committed first.</li>
 *   <li>Only after that commit, start the payment.</li>
 * </ol>
 *
 * Logging rule for this class: we log IDs and statuses only. We never log
 * client IDs, bank account IDs or amounts, because they are private.
 */
@Slf4j
@Service
public class PaymentInstructionEventHandlerImpl
        implements PaymentInstructionEventHandler {

    private final ProcessedEventRepository processedEventRepository;
    private final PaymentInstructionRepository paymentInstructionRepository;
    private final PaymentStatusHistoryRepository paymentStatusHistoryRepository;
    private final PaymentExecutionService paymentExecutionService;

    private final TransactionTemplate transactionTemplate;

    public PaymentInstructionEventHandlerImpl(
            ProcessedEventRepository processedEventRepository,
            PaymentInstructionRepository paymentInstructionRepository,
            PaymentStatusHistoryRepository paymentStatusHistoryRepository,
            PaymentExecutionService paymentExecutionService,
            PlatformTransactionManager transactionManager) {

        this.processedEventRepository = processedEventRepository;
        this.paymentInstructionRepository = paymentInstructionRepository;
        this.paymentStatusHistoryRepository = paymentStatusHistoryRepository;
        this.paymentExecutionService = paymentExecutionService;

        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public void handlePaymentInstructionCreated(PaymentInstructionCreatedEvent event) {

        validateEvent(event);

        log.info("Payment instruction event received. eventId={}, instructionId={}",
                event.getEventId(), event.getInstructionId());

        // Part 1: Record the event and move the instruction to PROCESSING.
        // This is committed before the payment starts.
        boolean shouldExecute = registerEventAndStartProcessing(event);

        // Part 2: Start the payment. The payment service manages its own
        // transactions. A duplicate event never gets here.
        if (shouldExecute) {
            paymentExecutionService.executePayment(event.getInstructionId());
        }
    }

    /**
     * Saves the event as "processed" and moves the instruction from PENDING
     * to PROCESSING, all in one transaction.
     *
     * The "processed" record has the event ID as its primary key, so the
     * database itself stops the same event from being accepted twice.
     *
     * @return true if the payment should start, false if the event was already handled
     */
    private boolean registerEventAndStartProcessing(PaymentInstructionCreatedEvent event) {

        Boolean shouldExecute = transactionTemplate.execute(transaction -> {

            // Try to save the event ID. It returns 0 if we saw this event before.
            int inserted = processedEventRepository.insertIfNotProcessed(
                    event.getEventId(),
                    event.getEventType(),
                    event.getInstructionId(),
                    LocalDateTime.now()
            );

            if (inserted == 0) {
                log.info("Duplicate event ignored. eventId={}", event.getEventId());
                return false;
            }

            PaymentInstruction instruction = paymentInstructionRepository
                    .findById(event.getInstructionId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Payment instruction not found: " + event.getInstructionId()
                    ));

            // Only a new instruction (PENDING) can start processing.
            if (!PaymentStatus.PENDING.equals(instruction.getPaymentStatus())) {
                throw new IllegalStateException(
                        "Payment instruction cannot be processed from status: "
                                + instruction.getPaymentStatus()
                );
            }

            instruction.setPaymentStatus(PaymentStatus.PROCESSING);
            paymentInstructionRepository.save(instruction);

            // The event ID is saved as the correlation ID, to link cause and effect.
            PaymentStatusHistory history = new PaymentStatusHistory();

            history.setPaymentInstruction(instruction);
            history.setPreviousStatus(PaymentStatus.PENDING);
            history.setNewStatus(PaymentStatus.PROCESSING);
            history.setChangeReason("Payment instruction event received for processing");
            history.setCorrelationId(event.getEventId().toString());

            paymentStatusHistoryRepository.save(history);

            log.info("Payment instruction {} moved to PROCESSING. eventId={}",
                    instruction.getInstructionId(), event.getEventId());

            return true;
        });

        return Boolean.TRUE.equals(shouldExecute);
    }

    /** Rejects an event that is missing key data or is of the wrong type. */
    private void validateEvent(PaymentInstructionCreatedEvent event) {

        if (event == null) {
            throw new IllegalArgumentException("Event cannot be null");
        }

        if (event.getEventId() == null) {
            throw new IllegalArgumentException("Event ID is required");
        }

        if (event.getInstructionId() == null) {
            throw new IllegalArgumentException("Instruction ID is required");
        }

        if (!EventType.PAYMENT_INSTRUCTION_CREATED.equals(event.getEventType())) {
            throw new IllegalArgumentException("Unsupported event type");
        }
    }
}
