package za.co.sanlam.lifeannuities.outbox;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import za.co.sanlam.lifeannuities.config.RabbitMQConfig;
import za.co.sanlam.lifeannuities.domain.EventType;
import za.co.sanlam.lifeannuities.domain.OutboxStatus;
import za.co.sanlam.lifeannuities.entity.OutboxEvent;
import za.co.sanlam.lifeannuities.repository.OutboxEventRepository;

/**
 * Sends the events saved in the outbox table to RabbitMQ.
 *
 * Every 5 seconds it reads the PENDING events and publishes them. An event
 * is marked PUBLISHED only after RabbitMQ confirms that it received it. If
 * publishing fails, the event stays PENDING and is tried again on the next run.
 *
 * Note: a failed event is retried without a limit in this version.
 *
 * Logging rule for this class: the event payload holds client and bank
 * details, so it is never written to the log. We log event IDs only.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxPublisher {

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;

    // IDs of events that are being sent right now. This stops the same event
    // from being sent twice at the same time by this application.
    private final Set<UUID> inFlightEvents = ConcurrentHashMap.newKeySet();

    /** Runs 5 seconds after the previous run finished. */
    @Scheduled(fixedDelay = 5000)
    public void publishPendingEvents() {

        List<OutboxEvent> pendingEvents = outboxEventRepository
                .findByPublishStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);

        if (pendingEvents.isEmpty()) {
            // This runs all the time, so only log at debug level.
            log.debug("No pending outbox events");
            return;
        }

        log.info("Found {} pending outbox event(s) to publish", pendingEvents.size());

        for (OutboxEvent event : pendingEvents) {
            publishEvent(event);
        }
    }

    /** Sends one event to RabbitMQ and waits for the confirmation in the background. */
    private void publishEvent(OutboxEvent event) {

        UUID eventId = event.getEventId();

        // Skip the event if it is already being sent.
        if (!inFlightEvents.add(eventId)) {
            log.debug("Outbox event {} is already being published", eventId);
            return;
        }

        try {
            CorrelationData correlationData = new CorrelationData(eventId.toString());

            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.PAYMENT_EXCHANGE,
                    getRoutingKey(event.getEventType()),
                    event.getPayload(),
                    message -> {
                        // These settings help the receiver to read and track the message.
                        message.getMessageProperties().setContentType("application/json");
                        message.getMessageProperties()
                                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        message.getMessageProperties().setMessageId(eventId.toString());
                        message.getMessageProperties().setType(event.getEventType());
                        return message;
                    },
                    correlationData
            );

            // RabbitMQ answers later. When it does, handlePublishResult runs.
            correlationData.getFuture().whenComplete((confirm, cause) ->
                    handlePublishResult(eventId, correlationData, confirm, cause));

        } catch (Exception exception) {
            // The message could not even be sent (for example RabbitMQ is down).
            try {
                recordFailure(eventId, exception.getMessage());
            } finally {
                inFlightEvents.remove(eventId);
            }

            log.error("Could not publish outbox event {}. It will be tried again.",
                    eventId, exception);
        }
    }

    /**
     * Runs when RabbitMQ answers. Marks the event PUBLISHED only if RabbitMQ
     * confirmed it AND the message reached a queue.
     */
    private void handlePublishResult(
            UUID eventId,
            CorrelationData correlationData,
            CorrelationData.Confirm confirm,
            Throwable cause) {

        try {
            // No answer, because of an error.
            if (cause != null) {
                log.error("RabbitMQ publishing failed for outbox event {}", eventId, cause);
                recordFailure(eventId, cause.getMessage());
                return;
            }

            // RabbitMQ answered "no".
            if (!confirm.ack()) {
                log.error("RabbitMQ did not accept outbox event {}. reason={}",
                        eventId, confirm.reason());
                recordFailure(eventId, confirm.reason());
                return;
            }

            // RabbitMQ took the message, but no queue wanted it.
            if (correlationData.getReturned() != null) {
                log.error("Outbox event {} was returned because it could not be routed to a queue",
                        eventId);
                recordFailure(eventId, "Message could not be routed to a queue");
                return;
            }

            markAsPublished(eventId);

            log.info("Outbox event {} published successfully", eventId);

        } finally {
            inFlightEvents.remove(eventId);
        }
    }

    /** Finds the routing key for an event type. Unknown types are rejected. */
    private String getRoutingKey(String eventType) {

        if (EventType.PAYMENT_INSTRUCTION_CREATED.equals(eventType)) {
            return RabbitMQConfig.PAYMENT_ROUTING_KEY;
        }

        throw new IllegalArgumentException("Unsupported outbox event type: " + eventType);
    }

    /** Marks the event as sent, so it is not picked up again. */
    private void markAsPublished(UUID eventId) {

        outboxEventRepository.findById(eventId).ifPresent(event -> {
            event.setPublishStatus(OutboxStatus.PUBLISHED);
            event.setPublishedAt(LocalDateTime.now());
            event.setLastError(null);

            outboxEventRepository.save(event);
        });
    }

    /** Counts the failure and keeps the error text. The event stays PENDING. */
    private void recordFailure(UUID eventId, String error) {

        outboxEventRepository.findById(eventId).ifPresent(event -> {
            event.setRetryCount(event.getRetryCount() + 1);
            event.setLastError(error);

            outboxEventRepository.save(event);

            log.warn("Outbox event {} failed to publish. retryCount={}",
                    eventId, event.getRetryCount());
        });
    }
}
