package com.paylink.paylink.payments.domain;

import static com.paylink.paylink.payments.domain.PaymentStatus.COMPLETED;
import static com.paylink.paylink.payments.domain.PaymentStatus.FAILED;
import static com.paylink.paylink.payments.domain.PaymentStatus.FUNDS_HELD;
import static com.paylink.paylink.payments.domain.PaymentStatus.INITIATED;
import static com.paylink.paylink.payments.domain.PaymentStatus.REFUNDED;
import static com.paylink.paylink.payments.domain.PaymentStatus.REJECTED;
import static com.paylink.paylink.payments.domain.PaymentStatus.SENT_TO_BILLER;
import static com.paylink.paylink.payments.domain.PaymentStatus.UNKNOWN;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Validates state edges only. Application orchestration must establish the required facts first.
 * FUNDS_HELD requires a successful hold. SENT_TO_BILLER follows the approved dispatch protocol,
 * including the committed dispatch claim. COMPLETED requires definitive success and atomic financial
 * settlement. FAILED requires definitive failure. REFUNDED requires successful hold release.
 * Neither financial nor provider evidence is checked here. Retry exhaustion leaves UNKNOWN unchanged.
 */
final class PaymentStateMachine {

    private static final Map<PaymentStatus, Set<PaymentStatus>> TRANSITIONS = transitions();

    PaymentStatus initialStatus() {
        return INITIATED;
    }

    boolean canTransition(PaymentStatus current, PaymentStatus target) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(target, "target");
        return TRANSITIONS.getOrDefault(current, Set.of()).contains(target);
    }

    PaymentStatus transition(PaymentStatus current, PaymentStatus target) {
        if (!canTransition(current, target)) {
            throw new InvalidPaymentTransitionException(current, target);
        }
        return target;
    }

    boolean isTerminal(PaymentStatus status) {
        Objects.requireNonNull(status, "status");
        return !TRANSITIONS.containsKey(status);
    }

    private static Map<PaymentStatus, Set<PaymentStatus>> transitions() {
        var transitions = new EnumMap<PaymentStatus, Set<PaymentStatus>>(PaymentStatus.class);
        transitions.put(INITIATED, targets(FUNDS_HELD, REJECTED));
        transitions.put(FUNDS_HELD, targets(SENT_TO_BILLER));
        transitions.put(SENT_TO_BILLER, targets(COMPLETED, FAILED, UNKNOWN));
        transitions.put(UNKNOWN, targets(COMPLETED, FAILED));
        transitions.put(FAILED, targets(REFUNDED));
        return Collections.unmodifiableMap(transitions);
    }

    private static Set<PaymentStatus> targets(PaymentStatus first, PaymentStatus... remaining) {
        return Collections.unmodifiableSet(EnumSet.of(first, remaining));
    }
}
