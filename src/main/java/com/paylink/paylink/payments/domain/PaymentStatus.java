package com.paylink.paylink.payments.domain;

enum PaymentStatus {
    INITIATED,
    FUNDS_HELD,
    SENT_TO_BILLER,
    COMPLETED,
    FAILED,
    UNKNOWN,
    REJECTED,
    REFUNDED
}
