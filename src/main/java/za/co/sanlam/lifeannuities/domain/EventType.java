package za.co.sanlam.lifeannuities.domain;

/**
 * The types of events this service sends through the outbox.
 */
public final class EventType {

    /** A new payment instruction was created. */
    public static final String PAYMENT_INSTRUCTION_CREATED = "PAYMENT_INSTRUCTION_CREATED";

    private EventType() {
        // Constants only. This class is not meant to be created.
    }
}
