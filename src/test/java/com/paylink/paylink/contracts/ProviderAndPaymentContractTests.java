package com.paylink.paylink.contracts;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryKind;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceSource;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ProviderAndPaymentContractTests {
    private static final ProviderCorrelation PROVIDER = new ProviderCorrelation("payment-1");
    private static final PaymentReference PAYMENT = new PaymentReference("payment-1");
    private static final ProviderEvidence EVIDENCE = new ProviderEvidence("verified-1");
    private static final CorrelationId TRACE = new CorrelationId(new UUID(0, 1));
    private static final Optional<String> RECEIPT = Optional.of("receipt-1");

    @ParameterizedTest
    @EnumSource(value = ResultKind.class, names = {"CONFIRMED", "DEFINITIVELY_FAILED"})
    void providerDefinitiveResultRequiresEvidence(ResultKind kind) {
        assertThrows(IllegalArgumentException.class,
                () -> new BillerResult(PROVIDER, kind, Optional.empty(), "provider-result", Optional.empty()));
        assertDoesNotThrow(
                () -> new BillerResult(PROVIDER, kind, Optional.of(EVIDENCE), "provider-result", Optional.empty()));
    }

    @ParameterizedTest
    @EnumSource(value = EvidenceKind.class, names = {"CONFIRMED", "DEFINITIVELY_FAILED"})
    void paymentDefinitiveOutcomeRequiresEvidence(EvidenceKind kind) {
        assertThrows(IllegalArgumentException.class, () -> outcome(kind, Optional.empty(), Optional.empty()));
        assertDoesNotThrow(() -> outcome(kind, Optional.of("verified-1"), Optional.empty()));
    }

    @Test
    void preservesASeparateReceiptOnlyForSuccess() {
        var result = new BillerResult(PROVIDER, ResultKind.CONFIRMED, Optional.of(EVIDENCE), "confirmed", RECEIPT);
        var observation = outcome(EvidenceKind.CONFIRMED, Optional.of(EVIDENCE.reference()),
                result.receiptReference());
        var view = view(PaymentState.COMPLETED, observation.receiptReference());

        assertEquals(Optional.of("verified-1"), observation.evidenceRef());
        assertEquals(Optional.of("receipt-1"), view.receiptReference());
        assertThrows(IllegalArgumentException.class,
                () -> new BillerResult(PROVIDER, ResultKind.UNCERTAIN, Optional.empty(), "timeout", RECEIPT));
        assertThrows(IllegalArgumentException.class, () -> outcome(EvidenceKind.PENDING, Optional.empty(), RECEIPT));
        assertThrows(IllegalArgumentException.class, () -> view(PaymentState.UNKNOWN, RECEIPT));
        assertDoesNotThrow(
                () -> new BillerResult(PROVIDER, ResultKind.UNCERTAIN, Optional.empty(), "timeout", Optional.empty()));
        assertDoesNotThrow(() -> view(PaymentState.COMPLETED, Optional.empty()));
    }

    @Test
    void inquiryAmountExistsOnlyForAnEvidencedQuote() {
        assertDoesNotThrow(() -> new InquiryResult(InquiryKind.QUOTED,
                Optional.of(egp("350")), Optional.of(EVIDENCE), "quoted"));
        assertThrows(IllegalArgumentException.class, () -> new InquiryResult(InquiryKind.QUOTED,
                Optional.of(egp("350")), Optional.empty(), "quoted"));
        assertThrows(IllegalArgumentException.class, () -> new InquiryResult(InquiryKind.UNAVAILABLE,
                Optional.of(egp("350")), Optional.empty(), "timeout"));
        assertDoesNotThrow(
                () -> new InquiryResult(InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(), "timeout"));
    }

    @Test
    void copiesSubscriberInputAndValidatesClientKey() {
        var fields = new HashMap<>(Map.of("meterNumber", "001"));
        var inquiry = new InquiryCommand(new ServiceId(new UUID(0, 2)), fields);
        var request = new BillerRequest(PROVIDER, "electricity", fields, egp("350"), EVIDENCE);
        fields.put("meterNumber", "999");

        assertEquals(Map.of("meterNumber", "001"), inquiry.subscriberFields());
        assertEquals(inquiry.subscriberFields(), request.subscriberFields());
        var quote = new QuoteId(new UUID(0, 3));
        assertDoesNotThrow(() -> new PayCommand(quote, "A".repeat(128)));
        assertThrows(IllegalArgumentException.class, () -> new PayCommand(quote, "A".repeat(129)));
        assertThrows(IllegalArgumentException.class, () -> new PayCommand(quote, "one,two"));
    }

    private static OutcomeEvidence outcome(EvidenceKind kind, Optional<String> evidence, Optional<String> receipt) {
        return new OutcomeEvidence(PAYMENT, "ElectroCo", EvidenceSource.BILLER_SUBMISSION,
                kind, "result", evidence, Instant.EPOCH, TRACE, receipt);
    }

    private static PaymentView view(PaymentState state, Optional<String> receipt) {
        return new PaymentView(PAYMENT, state, egp("350"), egp("2.50"), egp("352.50"), Optional.empty(), receipt);
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), Currency.getInstance("EGP"));
    }
}
