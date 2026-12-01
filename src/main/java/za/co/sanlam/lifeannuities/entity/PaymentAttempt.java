package za.co.sanlam.lifeannuities.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One try to send a payment to the payment host.
 *
 * An instruction can have more than one attempt. Each attempt has its own
 * request reference, which is the reference we send to the host and use to
 * ask the host about the payment later.
 */
@Entity
@Table(name = "payment_attempt")
@Getter
@Setter
@NoArgsConstructor
public class PaymentAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "attempt_id", updatable = false, nullable = false)
    private UUID attemptId;

    // The instruction this attempt belongs to. Loaded only when needed (LAZY).
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "instruction_id", nullable = false)
    private PaymentInstruction paymentInstruction;

    // 1 for the first attempt, 2 for the second, and so on.
    @Column(name = "attempt_number", nullable = false)
    private Integer attemptNumber;

    // The reference we send to the host. It is unique for every attempt.
    @Column(name = "request_reference", nullable = false, unique = true, length = 100)
    private String requestReference;

    // The host's own reference. It is empty if the host did not process the payment.
    @Column(name = "host_reference", length = 100)
    private String hostReference;

    // The status of this attempt. It uses the same values as PaymentStatus.
    @Column(name = "request_status", length = 30)
    private String requestStatus;

    // The status that the host sent back (for example ACCEPTED or TIMEOUT).
    @Column(name = "response_status", length = 30)
    private String responseStatus;

    @Column(name = "error_code", length = 50)
    private String errorCode;

    @Column(name = "error_description", length = 500)
    private String errorDescription;

    // When we sent the request, and when we saved the answer.
    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;
}
