package za.co.sanlam.lifeannuities.mapper;

import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;
import za.co.sanlam.lifeannuities.entity.PaymentInstruction;

/**
 * Converts a payment instruction (database object) into the response
 * that the API sends back to the caller.
 */
public final class PaymentInstructionMapper {

    private PaymentInstructionMapper() {
        // Helper methods only. This class is not meant to be created.
    }

    /**
     * Builds the API response for an instruction.
     *
     * @param instruction the saved payment instruction
     * @param message     a short note for the caller, for example "already exists"
     */
    public static PaymentInstructionResponse toResponse(
            PaymentInstruction instruction,
            String message) {

        return PaymentInstructionResponse.builder()
                .instructionId(instruction.getInstructionId())
                .annuityId(instruction.getAnnuityId())
                .clientId(instruction.getClientId())
                .paymentAmount(instruction.getPaymentAmount())
                .paymentFrequency(instruction.getPaymentFrequency())
                .paymentDay(instruction.getPaymentDay())
                .bankAccountId(instruction.getBankAccountId())
                .paymentReference(instruction.getPaymentReference())
                .paymentStatus(instruction.getPaymentStatus())
                .createdAt(instruction.getCreatedAt())
                .message(message)
                .build();
    }
}
