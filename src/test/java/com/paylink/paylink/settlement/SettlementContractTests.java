package com.paylink.paylink.settlement;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.settlement.api.SettlementPort.ImportCommand;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementRecordInput;
import org.junit.jupiter.api.Test;

class SettlementContractTests {
    @Test
    void importCommandDefensivelyCopiesRawEvidenceAndRecords() {
        var content = new byte[] {1, 2, 3};
        var record = record(1, "payment-1", "provider-1", "10.00", "EGP");
        var command = new ImportCommand("ElectroCo", "bank-feed", "file-1", content, List.of(record));
        content[0] = 9;

        assertArrayEquals(new byte[] {1, 2, 3}, command.originalContent());
        var returnedContent = command.originalContent();
        returnedContent[1] = 9;
        assertArrayEquals(new byte[] {1, 2, 3}, command.originalContent());
        assertTrue(command.records().contains(record));
        assertThrows(UnsupportedOperationException.class, () -> command.records().clear());
    }

    @Test
    void malformedAndAmbiguousRecordsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> record(1, null, null, "10.00", "EGP"));
        assertThrows(IllegalArgumentException.class,
                () -> record(1, "payment-1", null, "0.00", "EGP"));
        assertThrows(IllegalArgumentException.class,
                () -> record(1, "payment-1", null, "10.0000000000000000001", "EGP"));

        var one = record(1, "payment-1", null, "10.00", "EGP");
        assertThrows(IllegalArgumentException.class, () -> new ImportCommand("ElectroCo", "bank-feed",
                "file-duplicate-row", new byte[] {1}, List.of(one, one)));
    }

    private static SettlementRecordInput record(int number, String payment, String correlation,
            String amount, String currency) {
        return new SettlementRecordInput(number,
                Optional.ofNullable(payment).map(PaymentReference::new),
                Optional.ofNullable(correlation).map(ProviderCorrelation::new),
                Optional.empty(), new BigDecimal(amount), Currency.getInstance(currency));
    }
}
