package za.co.sanlam.lifeannuities.domain;

/**
 * The statuses of a payment instruction.
 *
 * A payment attempt uses the same words for its own request status.
 *
 * They are plain text constants (not a Java enum) because the database
 * columns store them as text.
 */
public final class PaymentStatus {

    /** The instruction was received and saved. Nothing has been sent yet. */
    public static final String PENDING = "PENDING";

    /** The payment event was received and payment execution has started. */
    public static final String PROCESSING = "PROCESSING";

    /** The payment host accepted the payment. This is a final status. */
    public static final String COMPLETED = "COMPLETED";

    /** The payment host rejected the payment, or was unavailable. Final status. */
    public static final String FAILED = "FAILED";

    /** We do not know if the payment happened (for example, after a timeout). */
    public static final String RECONCILIATION_PENDING = "RECONCILIATION_PENDING";

    private PaymentStatus() {
        // Constants only. This class is not meant to be created.
    }
}
