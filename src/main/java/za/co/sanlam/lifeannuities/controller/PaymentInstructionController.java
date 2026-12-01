package za.co.sanlam.lifeannuities.controller;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import za.co.sanlam.lifeannuities.dto.request.PaymentInstructionRequest;
import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;
import za.co.sanlam.lifeannuities.service.PaymentExecutionService;
import za.co.sanlam.lifeannuities.service.PaymentInstructionService;

import java.net.URI;
import java.util.UUID;

/**
 * The REST API for payment instructions.
 *
 * The controller only receives the request and returns the response.
 * The business work is done in the services.
 */
@RestController
@RequestMapping("/api/v1/payment-instructions")
public class PaymentInstructionController {

    private final PaymentInstructionService paymentInstructionService;
    private final PaymentExecutionService paymentExecutionService;

    public PaymentInstructionController(
            PaymentInstructionService paymentInstructionService,
            PaymentExecutionService paymentExecutionService) {

        this.paymentInstructionService = paymentInstructionService;
        this.paymentExecutionService = paymentExecutionService;
    }

    /**
     * Creates a payment instruction.
     *
     * The two headers make the request safe to repeat: the same source system
     * and idempotency key never create a second instruction.
     *
     * Returns 201 Created, 400 if the request is invalid, or 409 if the key
     * was already used with a different request.
     */
    @PostMapping
    public ResponseEntity<PaymentInstructionResponse> createPaymentInstruction(
            @Valid @RequestBody PaymentInstructionRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader("X-Source-System") String sourceSystem) {

        PaymentInstructionResponse response =
                paymentInstructionService.createPaymentInstruction(
                        request, idempotencyKey, sourceSystem);

        // The Location header tells the caller where to read the new instruction.
        URI location = ServletUriComponentsBuilder
                .fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.getInstructionId())
                .toUri();

        return ResponseEntity.created(location).body(response);
    }

    /**
     * Reconciles a payment instruction whose outcome is uncertain.
     * It checks the original payment with the host. It never pays again.
     *
     * Returns 200, 404 if the instruction does not exist, or 409 if the
     * instruction is not waiting for reconciliation.
     */
    @PostMapping("/{id}/reconciliation")
    public ResponseEntity<PaymentInstructionResponse> reconcilePayment(
            @PathVariable("id") UUID instructionId) {

        PaymentInstructionResponse response =
                paymentExecutionService.reconcilePayment(instructionId);

        return ResponseEntity.ok(response);
    }

    /**
     * Returns one payment instruction and its latest status.
     * Returns 404 if it does not exist.
     */
    @GetMapping("/{id}")
    public ResponseEntity<PaymentInstructionResponse> getPaymentInstruction(
            @PathVariable("id") UUID instructionId) {

        PaymentInstructionResponse response =
                paymentInstructionService.getPaymentInstruction(instructionId);

        return ResponseEntity.ok(response);
    }
}
