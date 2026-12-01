package za.co.sanlam.lifeannuities.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import za.co.sanlam.lifeannuities.dto.response.PaymentInstructionResponse;
import za.co.sanlam.lifeannuities.service.PaymentInstructionService;

import java.util.List;

/**
 * The REST API to look up payment instructions by annuity.
 *
 * It is a separate controller because its URL starts with /annuities.
 */
@RestController
@RequestMapping("/api/v1/annuities")
public class AnnuityPaymentInstructionController {

    private final PaymentInstructionService paymentInstructionService;

    public AnnuityPaymentInstructionController(
            PaymentInstructionService paymentInstructionService) {

        this.paymentInstructionService = paymentInstructionService;
    }

    /**
     * Lists the payment instructions of an annuity, newest first.
     * Returns an empty list (not an error) if the annuity has none.
     */
    @GetMapping("/{annuityId}/payment-instructions")
    public ResponseEntity<List<PaymentInstructionResponse>> getPaymentInstructionsByAnnuityId(
            @PathVariable("annuityId") String annuityId) {

        List<PaymentInstructionResponse> response =
                paymentInstructionService.getPaymentInstructionsByAnnuityId(annuityId);

        return ResponseEntity.ok(response);
    }
}
