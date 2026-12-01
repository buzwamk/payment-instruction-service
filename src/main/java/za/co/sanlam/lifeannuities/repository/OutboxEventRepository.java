package za.co.sanlam.lifeannuities.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import za.co.sanlam.lifeannuities.entity.OutboxEvent;

import java.util.List;
import java.util.UUID;

/**
 * Database access for outbox events.
 */
@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /** Finds the events with the given publish status, oldest first. */
    List<OutboxEvent> findByPublishStatusOrderByCreatedAtAsc(String publishStatus);
}
