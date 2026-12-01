package za.co.sanlam.lifeannuities.repository;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import za.co.sanlam.lifeannuities.domain.entity.ProcessedEvent;

/**
 * Database access for processed events (used to ignore repeated messages).
 */
public interface ProcessedEventRepository
        extends JpaRepository<ProcessedEvent, UUID> {

    /**
     * Saves the event as processed, but only if it is not saved yet.
     *
     * This is one single database statement, so two copies of the same event
     * cannot both succeed, even if they arrive at the same moment.
     * It must be called inside a transaction.
     *
     * @return 1 if the event is new, 0 if it was already processed
     */
    @Modifying
    @Query(value = """
        INSERT INTO processed_event (
            event_id,
            event_type,
            aggregate_id,
            processed_at
        )
        VALUES (
            :eventId,
            :eventType,
            :aggregateId,
            :processedAt
        )
        ON CONFLICT (event_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfNotProcessed(
            @Param("eventId") UUID eventId,
            @Param("eventType") String eventType,
            @Param("aggregateId") UUID aggregateId,
            @Param("processedAt") LocalDateTime processedAt
    );
}
