package za.co.sanlam.lifeannuities.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One instruction to pay an annuity client. This is the main record. It
 * holds the payment details and the current status.
 *
 * Two rules are enforced by the database:
 * <ul>
 *   <li>The same source system and idempotency key can be used only once.</li>
 *   <li>The payment reference is unique.</li>
 * </ul>
 */
@Entity
@Table(
        name = "payment_instruction",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_payment_source_idempotency",
                        columnNames = {"source_system", "idempotency_key"}
                ),
                @UniqueConstraint(
                        name = "uk_payment_reference",
                        columnNames = "payment_reference"
                )
        }
)
@Getter
@Setter
@NoArgsConstructor
public class PaymentInstruction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "instruction_id", updatable = false, nullable = false)
    private UUID instructionId;

    @Column(name = "annuity_id", nullable = false, length = 50)
    private String annuityId;

    @Column(name = "client_id", nullable = false, length = 50)
    private String clientId;

    @Column(name = "payment_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal paymentAmount;

    @Column(name = "payment_frequency", nullable = false, length = 20)
    private String paymentFrequency;

    @Column(name = "payment_day", nullable = false)
    private Integer paymentDay;

    @Column(name = "bank_account_id", nullable = false, length = 50)
    private String bankAccountId;

    // The caller's key that makes a request safe to repeat.
    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    // The system that sent the request. Used together with the idempotency key.
    @Column(name = "source_system", nullable = false, length = 50)
    private String sourceSystem;

    // Our own reference for this payment, created by this service.
    @Column(name = "payment_reference", nullable = false, unique = true, length = 100)
    private String paymentReference;

    // The current status. See PaymentStatus for the possible values.
    @Column(name = "payment_status", nullable = false, length = 30)
    private String paymentStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // The payment attempts of this instruction. The foreign key is stored on
    // the attempt, not here (that is why it says "mappedBy").
    // Only PERSIST and MERGE are cascaded. CascadeType.ALL would also delete
    // the attempts when an instruction is deleted, and attempts are audit
    // records that must be kept.
    @OneToMany(
            mappedBy = "paymentInstruction",
            cascade = {CascadeType.PERSIST, CascadeType.MERGE}
    )
    private List<PaymentAttempt> paymentAttempts = new ArrayList<>();

    // Sets the dates when the row is first saved.
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    // Refreshes the update date every time the row changes.
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
