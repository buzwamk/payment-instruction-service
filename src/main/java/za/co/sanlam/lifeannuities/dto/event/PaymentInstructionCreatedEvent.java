package za.co.sanlam.lifeannuities.dto.event;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The message sent through RabbitMQ when a payment instruction is created.
 *
 * It is the agreement (contract) between the sender and the receiver, so
 * change it carefully. It contains private details, so it must never be logged.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentInstructionCreatedEvent {

    // The ID of this event. Receivers use it to spot a message sent twice.
    private UUID eventId;

    private String eventType;

    private UUID instructionId;

    private String annuityId;

    private String clientId;

    private BigDecimal paymentAmount;

    private String paymentFrequency;

    private Integer paymentDay;

    private String bankAccountId;

    private String paymentReference;

    // When the event was created.
    private LocalDateTime occurredAt;
}
