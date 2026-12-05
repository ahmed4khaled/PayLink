package com.paylink.paylink.payments.domain;

final class InvalidPaymentTransitionException extends IllegalStateException {

    InvalidPaymentTransitionException(PaymentStatus current, PaymentStatus target) {
        super("Invalid payment transition from " + current + " to " + target);
    }
}
