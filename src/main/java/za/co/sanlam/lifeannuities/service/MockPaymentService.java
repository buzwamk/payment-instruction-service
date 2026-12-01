package za.co.sanlam.lifeannuities.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A fake version of the external payment host, used for the demo.
 *
 * Which result it gives is set in application.properties:
 * <pre>sanlam.payment.mock.outcome=SUCCESS</pre>
 *
 * Allowed values:
 * <ul>
 *   <li>SUCCESS - the host accepts the payment.</li>
 *   <li>REJECTED - the host rejects the payment.</li>
 *   <li>TEMPORARY_FAILURE - the host is temporarily unavailable.</li>
 *   <li>TIMEOUT_BEFORE_PROCESSING - the call times out before the host does anything.</li>
 *   <li>TIMEOUT_AFTER_PROCESSING - the host takes the payment, but the answer is lost.</li>
 *   <li>UNKNOWN - the host cannot say what happened.</li>
 * </ul>
 *
 * Important: the host's payment records are kept in memory only. They are
 * lost when the application restarts.
 */
@Slf4j
@Service
public class MockPaymentService {

    // The status values that the host can send back.
    public static final String ACCEPTED = "ACCEPTED";
    public static final String REJECTED = "REJECTED";
    public static final String TEMPORARY_FAILURE = "TEMPORARY_FAILURE";
    public static final String TIMEOUT = "TIMEOUT";
    public static final String UNKNOWN = "UNKNOWN";

    @Value("${sanlam.payment.mock.outcome:SUCCESS}")
    private String configuredOutcome;

    // The host's own record of payments it processed.
    // Key: the request reference of the payment attempt.
    private final Map<String, MockPaymentResult> paymentRecords =
            new ConcurrentHashMap<>();

    /**
     * Pretends to send a payment to the host.
     *
     * If the same request reference was already processed, the first result
     * is returned again. This is how a real host avoids paying twice.
     */
    public MockPaymentResult submitPayment(String requestReference) {

        log.info("Submitting payment to mock host. requestReference={}, configuredOutcome={}",
                requestReference, configuredOutcome);

        // Same reference as before: give back the first result, do not pay again.
        MockPaymentResult existingResult = paymentRecords.get(requestReference);

        if (existingResult != null) {
            log.info("Mock host already processed requestReference={}. Returning the first result.",
                    requestReference);
            return existingResult;
        }

        String outcome = configuredOutcome.toUpperCase().trim();

        switch (outcome) {

            case "SUCCESS":
                return processSuccessfulPayment(requestReference);

            case "REJECTED":
                return processRejectedPayment(requestReference);

            case "TEMPORARY_FAILURE":
                log.warn("Mock host is simulating a temporary failure. requestReference={}",
                        requestReference);
                return new MockPaymentResult(
                        TEMPORARY_FAILURE,
                        null,
                        "HOST_UNAVAILABLE",
                        "Payment host is temporarily unavailable"
                );

            case "TIMEOUT_BEFORE_PROCESSING":
                // The host did nothing, so it keeps no record of this payment.
                log.warn("Mock host is simulating a timeout before processing. requestReference={}",
                        requestReference);
                return new MockPaymentResult(
                        TIMEOUT,
                        null,
                        "TIMEOUT",
                        "Host timed out before processing the payment"
                );

            case "TIMEOUT_AFTER_PROCESSING":
                // The host takes the payment, but the answer is lost on the way back.
                // The caller sees a timeout, but the host has a record of the payment.
                processSuccessfulPayment(requestReference);

                log.warn("Mock host is simulating a timeout AFTER processing. requestReference={}",
                        requestReference);
                return new MockPaymentResult(
                        TIMEOUT,
                        null,
                        "TIMEOUT",
                        "Payment processed but host response timed out"
                );

            case "UNKNOWN":
                log.warn("Mock host is simulating an unknown outcome. requestReference={}",
                        requestReference);
                return new MockPaymentResult(
                        UNKNOWN,
                        null,
                        "UNKNOWN_OUTCOME",
                        "Payment outcome could not be established"
                );

            default:
                throw new IllegalArgumentException(
                        "Unsupported mock payment outcome: " + outcome
                );
        }
    }

    /**
     * Pretends to ask the host what happened to an earlier payment.
     * Returns empty if the host has no record of the request reference.
     */
    public Optional<MockPaymentResult> findPaymentStatus(String requestReference) {

        return Optional.ofNullable(paymentRecords.get(requestReference));
    }

    /** The host accepts the payment and keeps a record of it. */
    private MockPaymentResult processSuccessfulPayment(String requestReference) {

        MockPaymentResult result = new MockPaymentResult(
                ACCEPTED,
                "HOST-" + UUID.randomUUID(),
                "00",
                "Payment successfully processed"
        );

        paymentRecords.put(requestReference, result);

        log.info("Mock host accepted the payment. requestReference={}", requestReference);

        return result;
    }

    /** The host rejects the payment and keeps a record of it. */
    private MockPaymentResult processRejectedPayment(String requestReference) {

        MockPaymentResult result = new MockPaymentResult(
                REJECTED,
                "HOST-" + UUID.randomUUID(),
                "PAYMENT_REJECTED",
                "Payment was rejected by the host"
        );

        paymentRecords.put(requestReference, result);

        log.info("Mock host rejected the payment. requestReference={}", requestReference);

        return result;
    }

    /**
     * The answer from the host.
     *
     * @param status              one of ACCEPTED, REJECTED, TEMPORARY_FAILURE, TIMEOUT, UNKNOWN
     * @param hostReference       the host's own reference (only when the host processed the payment)
     * @param responseCode        a short code that explains the result
     * @param responseDescription the same result in plain words
     */
    public record MockPaymentResult(
            String status,
            String hostReference,
            String responseCode,
            String responseDescription
    ) {
    }
}
