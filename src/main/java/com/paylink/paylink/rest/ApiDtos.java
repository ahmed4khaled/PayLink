package com.paylink.paylink.rest;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.paylink.paylink.shared.Money;

public final class ApiDtos {
    private ApiDtos() { }

    public record MoneyDto(String amount, String currency) {
        static MoneyDto from(Money money) {
            return new MoneyDto(money.amount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                    money.currency().getCurrencyCode());
        }
    }

    public record OfferedQuoteDto(UUID quoteId, UUID serviceId, MoneyDto principal, MoneyDto fee,
            MoneyDto total, Instant expiresAt) { }

    public record InquiryProblemDto(String failure, String reasonCode) { }

    static Map<String, Object> from(com.paylink.paylink.payments.api.PaymentUseCases.PaymentView payment) {
        var body = new LinkedHashMap<String, Object>();
        body.put("reference", payment.reference().value());
        body.put("state", payment.state().name());
        body.put("principal", MoneyDto.from(payment.principal()));
        body.put("fee", MoneyDto.from(payment.fee()));
        body.put("total", MoneyDto.from(payment.total()));
        payment.resultCode().ifPresent(code -> body.put("resultCode", code));
        payment.receiptReference().ifPresent(receipt -> body.put("receiptReference", receipt));
        return body;
    }
}
