package za.co.sanlam.lifeannuities.service;

import za.co.sanlam.lifeannuities.dto.request.PaymentInstructionRequest;
import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;

import java.util.List;
import java.util.UUID;

/**
 * Creates and reads payment instructions.
 */
public interface PaymentInstructionService {

    /**
     * Creates a payment instruction.
     *
     * If the same source system and idempotency key were used before with the
     * same request, the existing instruction is returned. If they were used
     * with a different request, the call fails with 409 Conflict.
     */
    PaymentInstructionResponse createPaymentInstruction(
            PaymentInstructionRequest request,
            String idempotencyKey,
            String sourceSystem);

    /** Returns one payment instruction, or fails with 404 if it does not exist. */
    PaymentInstructionResponse getPaymentInstruction(UUID instructionId);

    /** Returns the instructions of an annuity, newest first. Empty if there are none. */
    List<PaymentInstructionResponse> getPaymentInstructionsByAnnuityId(String annuityId);
}
