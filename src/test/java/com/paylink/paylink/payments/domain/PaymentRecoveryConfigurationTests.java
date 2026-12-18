package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.paylink.paylink.integration.api.BillerAdapter;
import org.junit.jupiter.api.Test;

class PaymentRecoveryConfigurationTests {
    @Test
    void staleAndClaimIntervalsAreValidatedAgainstIndependentProviderTimeouts() {
        assertThrows(IllegalArgumentException.class, () -> recovery(Duration.ofSeconds(10),
                Duration.ofSeconds(30), Duration.ofSeconds(10), Duration.ofSeconds(30)));
        assertThrows(IllegalArgumentException.class, () -> recovery(Duration.ofSeconds(15),
                Duration.ofSeconds(20), Duration.ofSeconds(10), Duration.ofSeconds(20)));
        assertDoesNotThrow(() -> recovery(Duration.ofSeconds(15), Duration.ofSeconds(31),
                Duration.ofSeconds(10), Duration.ofSeconds(30)));
    }

    @Test
    void safetyIntervalsUseTheMaximumAcrossAllRegisteredAdapters() {
        assertThrows(IllegalArgumentException.class, () -> recoveryWithAdapters(Duration.ofSeconds(15),
                Duration.ofSeconds(60), List.of(adapter(Duration.ofSeconds(10), Duration.ofSeconds(20)),
                        adapter(Duration.ofSeconds(16), Duration.ofSeconds(40)))));
        assertThrows(IllegalArgumentException.class, () -> recoveryWithAdapters(Duration.ofSeconds(20),
                Duration.ofSeconds(40), List.of(adapter(Duration.ofSeconds(10), Duration.ofSeconds(20)),
                        adapter(Duration.ofSeconds(16), Duration.ofSeconds(40)))));
        assertDoesNotThrow(() -> recoveryWithAdapters(Duration.ofSeconds(17), Duration.ofSeconds(41),
                List.of(adapter(Duration.ofSeconds(10), Duration.ofSeconds(20)),
                        adapter(Duration.ofSeconds(16), Duration.ofSeconds(40)))));
    }

    private static PaymentRecoveryTransactions recovery(Duration staleAfter, Duration claimLease,
            Duration submissionTimeout, Duration statusTimeout) {
        return recoveryWithAdapters(staleAfter, claimLease,
                List.of(adapter(submissionTimeout, statusTimeout)));
    }

    private static PaymentRecoveryTransactions recoveryWithAdapters(Duration staleAfter, Duration claimLease,
            List<BillerAdapter> adapters) {
        return new PaymentRecoveryTransactions(null, null, null, null, null, Clock.systemUTC(),
                claimLease, staleAfter, 50, adapters);
    }

    private static BillerAdapter adapter(Duration submissionTimeout, Duration statusTimeout) {
        var adapter = mock(BillerAdapter.class);
        when(adapter.paymentSubmissionTimeout()).thenReturn(submissionTimeout);
        when(adapter.statusQueryTimeout()).thenReturn(statusTimeout);
        return adapter;
    }
}
