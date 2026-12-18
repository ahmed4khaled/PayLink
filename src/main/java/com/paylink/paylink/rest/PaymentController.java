package com.paylink.paylink.rest;

import java.net.URI;
import java.util.Map;

import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    private static final String PAYMENT_PATH = "/api/v1/payments/";
    private final PaymentUseCases payments;

    public PaymentController(PaymentUseCases payments) {
        this.payments = payments;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> pay(@Valid @RequestBody PaymentRequest request,
            HttpServletRequest httpRequest) {
        var command = new PaymentUseCases.PayCommand(new QuoteId(request.quoteId()), request.idempotencyKey());
        var result = payments.pay(command,
                com.paylink.paylink.web.security.AuthenticatedSessionContext.actor());
        var status = result.disposition() == PaymentUseCases.PayDisposition.CREATED
                ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status)
                .header(HttpHeaders.LOCATION, location(result.payment().reference()).toString())
                .body(ApiDtos.from(result.payment()));
    }

    @GetMapping("/{reference}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String reference,
            HttpServletRequest httpRequest) {
        final PaymentReference paymentReference;
        try {
            paymentReference = new PaymentReference(reference);
        } catch (IllegalArgumentException invalid) {
            throw new InvalidPaymentReferenceException();
        }
        var payment = payments.get(paymentReference,
                com.paylink.paylink.web.security.AuthenticatedSessionContext.actor());
        return ResponseEntity.ok().body(ApiDtos.from(payment));
    }

    private static URI location(PaymentReference reference) {
        return URI.create(PAYMENT_PATH + reference.value());
    }
}
