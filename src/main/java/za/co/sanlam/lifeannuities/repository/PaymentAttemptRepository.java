package za.co.sanlam.lifeannuities.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import za.co.sanlam.lifeannuities.entity.PaymentAttempt;

import java.util.Optional;
import java.util.UUID;

/**
 * Database access for payment attempts.
 */
@Repository
public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {

    /** Finds the latest attempt (highest attempt number) of an instruction. */
    Optional<PaymentAttempt> findTopByPaymentInstructionInstructionIdOrderByAttemptNumberDesc(
            UUID instructionId);
}
