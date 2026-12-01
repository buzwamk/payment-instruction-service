package za.co.sanlam.lifeannuities.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import za.co.sanlam.lifeannuities.entity.PaymentStatusHistory;

import java.util.UUID;

/**
 * Database access for the status history of payment instructions.
 */
@Repository
public interface PaymentStatusHistoryRepository extends JpaRepository<PaymentStatusHistory, UUID> {
}
