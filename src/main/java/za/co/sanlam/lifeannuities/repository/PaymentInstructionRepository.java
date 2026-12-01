package za.co.sanlam.lifeannuities.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import za.co.sanlam.lifeannuities.entity.PaymentInstruction;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Database access for payment instructions.
 */
@Repository
public interface PaymentInstructionRepository extends JpaRepository<PaymentInstruction, UUID> {

    /** Finds an earlier request with the same source system and idempotency key. */
    Optional<PaymentInstruction> findBySourceSystemAndIdempotencyKey(
            String sourceSystem, String idempotencyKey);

    /** Finds all instructions of an annuity, newest first. */
    List<PaymentInstruction> findByAnnuityIdOrderByCreatedAtDesc(String annuityId);
}
