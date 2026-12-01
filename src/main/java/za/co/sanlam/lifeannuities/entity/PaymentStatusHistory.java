package za.co.sanlam.lifeannuities.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One row for every status change of a payment instruction.
 *
 * Rows are only added, never changed, so we always have a full audit trail
 * of what happened to a payment and why.
 */
@Entity
@Table(name = "payment_status_history")
@Getter
@Setter
@NoArgsConstructor
public class PaymentStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "history_id", updatable = false, nullable = false)
    private UUID historyId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "instruction_id", nullable = false)
    private PaymentInstruction paymentInstruction;

    // Empty for the very first status of an instruction.
    @Column(name = "previous_status", length = 30)
    private String previousStatus;

    @Column(name = "new_status", nullable = false, length = 30)
    private String newStatus;

    // A short explanation of why the status changed.
    @Column(name = "change_reason", length = 500)
    private String changeReason;

    // Links the change to its cause: an event ID or an attempt request reference.
    @Column(name = "correlation_id", length = 100)
    private String correlationId;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private LocalDateTime changedAt;

    // Sets the time when the row is first saved.
    @PrePersist
    protected void onCreate() {
        changedAt = LocalDateTime.now();
    }
}
