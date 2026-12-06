package com.paylink.paylink.payments.domain;

import static com.paylink.paylink.payments.domain.PaymentStatus.COMPLETED;
import static com.paylink.paylink.payments.domain.PaymentStatus.FAILED;
import static com.paylink.paylink.payments.domain.PaymentStatus.FUNDS_HELD;
import static com.paylink.paylink.payments.domain.PaymentStatus.INITIATED;
import static com.paylink.paylink.payments.domain.PaymentStatus.REFUNDED;
import static com.paylink.paylink.payments.domain.PaymentStatus.REJECTED;
import static com.paylink.paylink.payments.domain.PaymentStatus.SENT_TO_BILLER;
import static com.paylink.paylink.payments.domain.PaymentStatus.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class PaymentStateMachineTests {

    private static final Set<Edge> LEGAL_EDGES = Set.of(
            new Edge(INITIATED, FUNDS_HELD),
            new Edge(INITIATED, REJECTED),
            new Edge(FUNDS_HELD, SENT_TO_BILLER),
            new Edge(SENT_TO_BILLER, COMPLETED),
            new Edge(SENT_TO_BILLER, FAILED),
            new Edge(SENT_TO_BILLER, UNKNOWN),
            new Edge(UNKNOWN, COMPLETED),
            new Edge(UNKNOWN, FAILED),
            new Edge(FAILED, REFUNDED));

    private final PaymentStateMachine machine = new PaymentStateMachine();

    @Test
    void startsInitiatedAndDefinesExactlyEightStates() {
        assertEquals(INITIATED, machine.initialStatus());
        assertEquals(8, PaymentStatus.values().length);
    }

    @Test
    void allowsExactlyNineOfTheSixtyFourOrderedPairs() {
        long legal = orderedPairs().filter(edge -> machine.canTransition(edge.current(), edge.target())).count();
        assertEquals(9, legal);
        assertEquals(55, orderedPairs().count() - legal);
    }

    @ParameterizedTest(name = "{0} -> {1}, legal = {2}")
    @MethodSource("transitionCases")
    void enforcesTheCompleteTransitionMatrix(PaymentStatus current, PaymentStatus target, boolean legal) {
        assertEquals(legal, machine.canTransition(current, target));
        if (legal) {
            assertEquals(target, machine.transition(current, target));
        } else {
            var failure = assertThrows(InvalidPaymentTransitionException.class,
                    () -> machine.transition(current, target));
            assertEquals("Invalid payment transition from " + current + " to " + target, failure.getMessage());
        }
    }

    @Test
    void completesAfterSuccessfulDispatch() {
        assertLifecycle(FUNDS_HELD, SENT_TO_BILLER, COMPLETED);
    }

    @Test
    void refundsAfterConfirmedFailureAndRelease() {
        assertLifecycle(FUNDS_HELD, SENT_TO_BILLER, FAILED, REFUNDED);
    }

    @Test
    void completesWhenUnknownResolvesSuccessfully() {
        assertLifecycle(FUNDS_HELD, SENT_TO_BILLER, UNKNOWN, COMPLETED);
    }

    @Test
    void refundsWhenUnknownResolvesAsFailureAndFundsAreReleased() {
        assertLifecycle(FUNDS_HELD, SENT_TO_BILLER, UNKNOWN, FAILED, REFUNDED);
    }

    @Test
    void rejectsAtAdmission() {
        assertLifecycle(REJECTED);
    }

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void identifiesTerminalStates(PaymentStatus status) {
        assertEquals(Set.of(COMPLETED, REJECTED, REFUNDED).contains(status), machine.isTerminal(status));
    }

    @Test
    void rejectsNullCurrentState() {
        assertEquals("current", assertThrows(NullPointerException.class,
                () -> machine.canTransition(null, FUNDS_HELD)).getMessage());
        assertEquals("current", assertThrows(NullPointerException.class,
                () -> machine.transition(null, FUNDS_HELD)).getMessage());
    }

    @Test
    void rejectsNullTargetState() {
        assertEquals("target", assertThrows(NullPointerException.class,
                () -> machine.canTransition(INITIATED, null)).getMessage());
        assertEquals("target", assertThrows(NullPointerException.class,
                () -> machine.transition(INITIATED, null)).getMessage());
    }

    @Test
    void rejectsNullTerminalStateArgument() {
        assertEquals("status", assertThrows(NullPointerException.class, () -> machine.isTerminal(null)).getMessage());
    }

    private void assertLifecycle(PaymentStatus... targets) {
        PaymentStatus current = machine.initialStatus();
        for (PaymentStatus target : targets) {
            current = machine.transition(current, target);
            assertEquals(target, current);
        }
    }

    private static Stream<Arguments> transitionCases() {
        return orderedPairs().map(edge -> Arguments.of(edge.current(), edge.target(), LEGAL_EDGES.contains(edge)));
    }

    private static Stream<Edge> orderedPairs() {
        return Arrays.stream(PaymentStatus.values()).flatMap(current ->
                Arrays.stream(PaymentStatus.values()).map(target -> new Edge(current, target)));
    }

    private record Edge(PaymentStatus current, PaymentStatus target) {
    }
}
