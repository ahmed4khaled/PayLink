package com.paylink.paylink.notifications.domain;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.Map;

import com.paylink.paylink.payments.api.PaymentOutcomeEvent;
import com.paylink.paylink.payments.api.PaymentOutcomeEvent.Outcome;

/** Creates plain, customer-safe text from confirmed outcome facts. */
public final class NotificationMessageFactory {
    private static final Map<String, String> SAFE_FAILURE_REASONS = Map.of(
            "meter-not-found", "Reason: The billing reference could not be found.",
            "invalid-billing-reference", "Reason: The billing reference could not be verified.",
            "declined", "Reason: The biller declined the payment.",
            "payment-refused", "Reason: The biller declined the payment.",
            "BILL_AMOUNT_EXCEEDED", "Reason: The payment amount exceeds the current bill amount.");

    public String create(PaymentOutcomeEvent notice) {
        if (notice.outcome() == Outcome.SUCCESS) {
            var amount = NumberFormat.getNumberInstance(Locale.ROOT);
            amount.setMinimumFractionDigits(2);
            amount.setMaximumFractionDigits(2);
            return "Your PayLink payment was successful.\nReference: " + notice.reference().value()
                    + "\nTotal: " + notice.confirmedTotal().currency().getCurrencyCode() + " "
                    + amount.format(notice.confirmedTotal().amount());
        }
        var baseMessage = "Your PayLink payment could not be completed.\nReference: "
                + notice.reference().value();
        return notice.safeResultCode().map(SAFE_FAILURE_REASONS::get).map(reason -> baseMessage
                + "\n" + reason).orElse(baseMessage);
    }
}
