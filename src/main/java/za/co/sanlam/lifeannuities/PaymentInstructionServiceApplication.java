package za.co.sanlam.lifeannuities;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Starts the Payment Instruction Service.
 *
 * This class sits in the top package, so Spring finds all the other
 * classes in the packages below it.
 *
 * Scheduling is switched on because the outbox publisher runs on a timer.
 */
@SpringBootApplication
@EnableScheduling
public class PaymentInstructionServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentInstructionServiceApplication.class, args);
    }
}
