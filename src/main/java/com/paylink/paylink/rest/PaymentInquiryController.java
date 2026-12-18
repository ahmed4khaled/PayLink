package com.paylink.paylink.rest;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryProblem;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentInquiryController {
    private final PaymentUseCases payments;

    public PaymentInquiryController(PaymentUseCases payments) {
        this.payments = payments;
    }

    @PostMapping("/inquiries")
    public ResponseEntity<?> inquire(@Valid @RequestBody InquiryRequest request, HttpServletRequest httpRequest) {
        var command = new InquiryCommand(new ServiceId(request.serviceId()), request.subscriberFields());
        final com.paylink.paylink.payments.api.PaymentUseCases.QuoteView result;
        try {
            result = payments.inquire(command, com.paylink.paylink.web.security.AuthenticatedSessionContext.actor());
        } catch (com.paylink.paylink.catalog.api.CatalogPort.InvalidSubscriberFieldsException invalid) {
            throw invalid;
        } catch (IllegalArgumentException unexpected) {
            throw new org.springframework.web.server.ServerErrorException("Inquiry failed", unexpected);
        }
        if (result instanceof OfferedQuote quote) {
            return ResponseEntity.status(HttpStatus.CREATED).body(new ApiDtos.OfferedQuoteDto(
                    quote.quoteId().value(), quote.serviceId().value(), ApiDtos.MoneyDto.from(quote.principal()),
                    ApiDtos.MoneyDto.from(quote.fee()), ApiDtos.MoneyDto.from(quote.total()), quote.expiresAt()));
        }
        var problem = (InquiryProblem) result;
        var status = problem.failure() == com.paylink.paylink.payments.api.PaymentUseCases.InquiryFailure.REFUSED
                ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status)
                .body(new ApiDtos.InquiryProblemDto(problem.failure().name(), problem.reasonCode()));
    }
}
