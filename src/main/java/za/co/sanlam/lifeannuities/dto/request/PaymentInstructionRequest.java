package za.co.sanlam.lifeannuities.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * The request body to create a payment instruction.
 *
 * Each field has a validation rule. If a rule is broken, the API answers
 * with 400 Bad Request and the message below.
 */
@Getter
@Setter
@NoArgsConstructor
public class PaymentInstructionRequest {

    @NotBlank(message = "Annuity ID is required")
    private String annuityId;

    @NotBlank(message = "Client ID is required")
    private String clientId;

    // At least 0.01 and at most 2 decimal places.
    @NotNull(message = "Payment amount is required")
    @DecimalMin(value = "0.01",
            message = "Payment amount must be greater than zero")
    @Digits(integer = 17, fraction = 2,
            message = "Payment amount must have no more than 2 decimal places")
    private BigDecimal paymentAmount;

    @NotBlank(message = "Payment frequency is required")
    private String paymentFrequency;

    // The day of the month on which the payment is made (1 to 31).
    @NotNull(message = "Payment day is required")
    @Min(value = 1, message = "Payment day must be at least 1")
    @Max(value = 31, message = "Payment day cannot exceed 31")
    private Integer paymentDay;

    @NotBlank(message = "Bank account ID is required")
    private String bankAccountId;
}
