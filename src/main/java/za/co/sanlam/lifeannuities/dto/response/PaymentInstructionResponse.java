package za.co.sanlam.lifeannuities.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * What the API returns for a payment instruction.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentInstructionResponse {

    private UUID instructionId;

    private String annuityId;

    private String clientId;

    private BigDecimal paymentAmount;

    private String paymentFrequency;

    private Integer paymentDay;

    private String bankAccountId;

    private String paymentReference;

    // The latest status of the instruction (for example PENDING or COMPLETED).
    private String paymentStatus;

    private LocalDateTime createdAt;

    // A short note for the caller, for example "already exists".
    private String message;
}
