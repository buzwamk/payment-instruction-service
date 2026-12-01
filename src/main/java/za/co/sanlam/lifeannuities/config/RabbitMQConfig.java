package za.co.sanlam.lifeannuities.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Sets up the RabbitMQ exchanges and queues.
 *
 * Spring creates them in RabbitMQ the first time the application connects.
 *
 * How a message travels:
 * <pre>
 * payment exchange --(routing key)--> payment queue
 *                                         |
 *                          (rejected without retry)
 *                                         v
 * dead-letter exchange ---------> dead-letter queue
 * </pre>
 */
@Configuration
public class RabbitMQConfig {

    // The main exchange. The outbox publisher sends events here.
    public static final String PAYMENT_EXCHANGE = "sanlam.payment.exchange";

    // The queue that the payment consumer reads from.
    public static final String PAYMENT_QUEUE = "sanlam.payment.instruction.queue";

    // The label that sends a "payment instruction created" event to the queue.
    public static final String PAYMENT_ROUTING_KEY = "payment.instruction.created";

    // Dead-letter setup: a message that can never be processed is moved here,
    // so it is kept for checking and is not retried forever.
    public static final String PAYMENT_DEAD_LETTER_EXCHANGE = "sanlam.payment.dlx";
    public static final String PAYMENT_DEAD_LETTER_QUEUE = "sanlam.payment.instruction.dlq";
    public static final String PAYMENT_DEAD_LETTER_ROUTING_KEY = "payment.instruction.dead";

    /** The main exchange. It is durable, so it survives a RabbitMQ restart. */
    @Bean
    public TopicExchange paymentExchange() {
        return new TopicExchange(PAYMENT_EXCHANGE, true, false);
    }

    /**
     * The main queue. It is durable. A rejected message is sent to the
     * dead-letter exchange.
     */
    @Bean
    public Queue paymentInstructionQueue() {
        return QueueBuilder
                .durable(PAYMENT_QUEUE)
                .deadLetterExchange(PAYMENT_DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(PAYMENT_DEAD_LETTER_ROUTING_KEY)
                .build();
    }

    /** Connects the main exchange to the main queue. */
    @Bean
    public Binding paymentInstructionBinding() {
        return BindingBuilder
                .bind(paymentInstructionQueue())
                .to(paymentExchange())
                .with(PAYMENT_ROUTING_KEY);
    }

    /** The dead-letter exchange. */
    @Bean
    public DirectExchange paymentDeadLetterExchange() {
        return new DirectExchange(PAYMENT_DEAD_LETTER_EXCHANGE, true, false);
    }

    /** The dead-letter queue, where rejected messages wait to be checked. */
    @Bean
    public Queue paymentInstructionDeadLetterQueue() {
        return QueueBuilder
                .durable(PAYMENT_DEAD_LETTER_QUEUE)
                .build();
    }

    /** Connects the dead-letter exchange to the dead-letter queue. */
    @Bean
    public Binding paymentInstructionDeadLetterBinding() {
        return BindingBuilder
                .bind(paymentInstructionDeadLetterQueue())
                .to(paymentDeadLetterExchange())
                .with(PAYMENT_DEAD_LETTER_ROUTING_KEY);
    }
}
