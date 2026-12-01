package za.co.sanlam.lifeannuities.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A message waiting to be sent to RabbitMQ (the "transactional outbox").
 *
 * It is saved in the same database transaction as the payment instruction.
 * A separate publisher sends it later. So if RabbitMQ is down, the message
 * is not lost.
 */
@Entity
@Table(name = "outbox_event")
@Getter
@Setter
@NoArgsConstructor
public class OutboxEvent {

    // Set by our code, not by the database, so the same ID can also be put
    // inside the message before the row is saved.
    @Id
    @Column(name = "event_id", updatable = false, nullable = false)
    private UUID eventId;

    // The ID of the thing the event is about (here: the payment instruction).
    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    // The message itself, as JSON text.
    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    // PENDING until RabbitMQ confirms it, then PUBLISHED. See OutboxStatus.
    @Column(name = "publish_status", nullable = false, length = 30)
    private String publishStatus;

    // How many times sending failed.
    @Column(name = "retry_count", nullable = false)
    private Integer retryCount = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    // The reason of the last failure, kept for investigation.
    @Column(name = "last_error", length = 1000)
    private String lastError;

    // Sets the creation time when the row is first saved.
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
