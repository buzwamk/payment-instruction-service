package za.co.sanlam.lifeannuities.service;

import za.co.sanlam.lifeannuities.dto.event.PaymentInstructionCreatedEvent;

/**
 * Handles events that come from the message queue.
 */
public interface PaymentInstructionEventHandler {

    /**
     * Handles a "payment instruction created" event.
     *
     * The same event can arrive more than once. A repeated event is
     * recognised and ignored, so a payment is never started twice.
     */
    void handlePaymentInstructionCreated(PaymentInstructionCreatedEvent event);
}
