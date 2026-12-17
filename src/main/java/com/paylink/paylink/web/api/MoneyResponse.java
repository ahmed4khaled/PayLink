package com.paylink.paylink.web.api;

import java.util.Currency;

import com.paylink.paylink.shared.Money;

/** JSON-safe exact money representation; amounts stay decimal strings on the wire. */
public record MoneyResponse(String amount, String currency) {
    public static MoneyResponse from(Money money) {
        return new MoneyResponse(money.amount().toPlainString(), money.currency().getCurrencyCode());
    }

    public static MoneyResponse egp(java.math.BigDecimal amount) {
        return new MoneyResponse(amount.toPlainString(), Currency.getInstance("EGP").getCurrencyCode());
    }
}
