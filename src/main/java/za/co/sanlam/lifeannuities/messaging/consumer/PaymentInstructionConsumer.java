package za.co.sanlam.lifeannuities.messaging.consumer;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import za.co.sanlam.lifeannuities.config.RabbitMQConfig;
import za.co.sanlam.lifeannuities.dto.event.PaymentInstructionCreatedEvent;
import za.co.sanlam.lifeannuities.service.PaymentInstructionEventHandler;

/**
 * Listens to the payment queue and passes each event to the event handler.
 *
 * What happens when something goes wrong:
 * <ul>
 *   <li>The message can never succeed (bad JSON, missing data, unknown
 *       instruction, wrong status): it is rejected and RabbitMQ moves it to
 *       the dead-letter queue, where it can be inspected.</li>
 *   <li>Anything else (for example the database is down): the message is put
 *       back on the queue and tried again.</li>
 * </ul>
 *
 * Logging rule for this class: the message text holds client and bank
 * details, so it is never written to the log.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentInstructionConsumer {

    private final ObjectMapper objectMapper;

    private final PaymentInstructionEventHandler eventHandler;

    @RabbitListener(queues = RabbitMQConfig.PAYMENT_QUEUE)
    public void consume(String message) {

        log.debug("Message received from the payment queue ({} characters)", message.length());

        try {
            // Step 1: Turn the JSON text into an event object.
            PaymentInstructionCreatedEvent event =
                    objectMapper.readValue(message, PaymentInstructionCreatedEvent.class);

            // Step 2: Let the business layer handle the event.
            eventHandler.handlePaymentInstructionCreated(event);

            log.info("Payment instruction event handled successfully. eventId={}",
                    event.getEventId());

        } catch (JacksonException exception) {

            // The message is not valid JSON for our event. We only log the
            // error type, because the error text can contain part of the message.
            log.error("Rejecting message to the dead-letter queue: it could not be read as an event. "
                            + "errorType={}, length={}",
                    exception.getClass().getSimpleName(), message.length());

            throw new AmqpRejectAndDontRequeueException(
                    "Payment instruction event cannot be read", exception);

        } catch (IllegalArgumentException | IllegalStateException exception) {

            // The event can never succeed (for example: unknown instruction or
            // wrong status). Trying again will not help, so reject it.
            // The error text only contains IDs and statuses.
            log.error("Rejecting event to the dead-letter queue: {}",
                    exception.getMessage(), exception);

            throw new AmqpRejectAndDontRequeueException(
                    "Payment instruction event cannot be processed", exception);

        } catch (Exception exception) {

            // A temporary problem (for example the database is down).
            // The handler transaction was rolled back, so the message goes
            // back on the queue and is tried again.
            log.error("Temporary error while handling the event. It will be tried again.",
                    exception);

            throw new IllegalStateException(
                    "Payment instruction event processing failed", exception);
        }
    }
}
