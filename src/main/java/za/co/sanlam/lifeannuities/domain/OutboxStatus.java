package za.co.sanlam.lifeannuities.domain;

/**
 * The publish status of an outbox event.
 */
public final class OutboxStatus {

    /** The event is saved but has not been sent to RabbitMQ yet. */
    public static final String PENDING = "PENDING";

    /** RabbitMQ confirmed that it received the event. */
    public static final String PUBLISHED = "PUBLISHED";

    private OutboxStatus() {
        // Constants only. This class is not meant to be created.
    }
}
