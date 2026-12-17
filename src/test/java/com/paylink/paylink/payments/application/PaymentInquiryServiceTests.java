package com.paylink.paylink.payments.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.fees.api.FeePort;
import com.paylink.paylink.fees.api.FeePort.FeeQuote;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryKind;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryProblem;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.configuration.PaymentQuoteProperties;
import com.paylink.paylink.payments.domain.PaymentQuotePersistence;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PaymentInquiryServiceTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final Instant NOW = Instant.parse("2026-12-07T22:02:03.123456789Z");
    private static final Instant TRUNCATED_NOW = Instant.parse("2026-12-07T22:02:03.123456Z");
    private static final LocalDate CAIRO_DATE = LocalDate.of(2026, 12, 8);
    private static final ServiceId SERVICE_ID = new ServiceId(UUID.fromString("11111111-1111-4111-8111-111111111111"));
    private static final UUID BILLER_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final Map<String, String> SUBSCRIBER = Map.of("meterNumber", "0012345678");

    @Test
    void customerInquiryRoutesValidatesPricesAndPersistsImmutableQuote() {
        var fixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));

        var view = fixture.service.inquire(new InquiryCommand(SERVICE_ID, SUBSCRIBER), fixture.actor);

        var offered = assertInstanceOf(OfferedQuote.class, view);
        assertEquals(SERVICE_ID, offered.serviceId());
        assertEquals(egp("350.00"), offered.principal());
        assertEquals(egp("2.50"), offered.fee());
        assertEquals(egp("352.50"), offered.total());
        assertEquals(TRUNCATED_NOW.plusSeconds(300), offered.expiresAt());

        verify(fixture.accounts).get(fixture.actor.accountId());
        verify(fixture.accounts, never()).lockForAdmission(any());
        verify(fixture.catalog).validateSubscriberFields(fixture.definition, SUBSCRIBER);

        var billInquiryCaptor = ArgumentCaptor.forClass(BillInquiry.class);
        verify(fixture.electroCo).inquire(billInquiryCaptor.capture());
        assertEquals("electricity", billInquiryCaptor.getValue().providerServiceCode());
        assertEquals(SUBSCRIBER, billInquiryCaptor.getValue().subscriberFields());
        assertEquals(fixture.actor.correlationId(), billInquiryCaptor.getValue().traceId());
        verify(fixture.electroCo, never()).submit(any());
        verifyNoInteractions(fixture.otherBiller);

        verify(fixture.fees).quote(SERVICE_ID, egp("350.00"), CAIRO_DATE);

        var persistedCaptor = ArgumentCaptor.forClass(PaymentQuotePersistence.NewQuote.class);
        verify(fixture.persistence).persist(persistedCaptor.capture());
        var persisted = persistedCaptor.getValue();
        assertEquals(offered.quoteId(), persisted.quoteId());
        assertEquals(fixture.actor.accountId(), persisted.payerAccountId());
        assertEquals(SERVICE_ID, persisted.serviceId());
        assertEquals(BILLER_ID, persisted.billerId());
        assertEquals("ElectroCo", persisted.billerCode());
        assertEquals("electricity", persisted.providerServiceCode());
        assertEquals(SUBSCRIBER, persisted.subscriberFields());
        assertEquals(egp("350.00"), persisted.principal());
        assertEquals(egp("2.50"), persisted.fee());
        assertEquals(egp("352.50"), persisted.total());
        assertEquals(CAIRO_DATE, persisted.pricingBusinessDate());
        assertEquals("fee-rule:1", persisted.pricingEvidenceRef());
        assertEquals("ev-quote-1", persisted.inquiryEvidenceRef());
        assertEquals(TRUNCATED_NOW, persisted.createdAt());
        assertEquals(TRUNCATED_NOW.plusSeconds(300), persisted.expiresAt());
    }

    @Test
    void agentInquirySucceedsAndUsesConfigurableLifetime() {
        var fixture = new Fixture(AccountRole.AGENT, Duration.ofMinutes(2));

        var view = fixture.service.inquire(new InquiryCommand(SERVICE_ID, SUBSCRIBER), fixture.actor);

        var offered = assertInstanceOf(OfferedQuote.class, view);
        assertEquals(TRUNCATED_NOW.plusSeconds(120), offered.expiresAt());
        verify(fixture.persistence).persist(any());
    }

    @Test
    void usesSingleTimeCaptureSoPricingAndQuoteShareCairoBusinessDateAcrossMidnight() {
        var fixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        when(fixture.clock.instant())
                .thenReturn(Instant.parse("2026-12-07T21:59:59.500000Z"))
                .thenReturn(Instant.parse("2026-12-07T22:00:00.500000Z"));
        var expectedDate = LocalDate.of(2026, 12, 7);
        when(fixture.fees.quote(SERVICE_ID, egp("350.00"), expectedDate)).thenReturn(
                new FeeQuote(SERVICE_ID, expectedDate, egp("350.00"), egp("2.50"), egp("352.50"), "fee-rule:1"));

        var offered = assertInstanceOf(OfferedQuote.class,
                fixture.service.inquire(new InquiryCommand(SERVICE_ID, SUBSCRIBER), fixture.actor));

        assertEquals(Instant.parse("2026-12-07T21:59:59.500000Z").plusSeconds(300), offered.expiresAt());
        var persistedCaptor = ArgumentCaptor.forClass(PaymentQuotePersistence.NewQuote.class);
        verify(fixture.persistence).persist(persistedCaptor.capture());
        assertEquals(expectedDate, persistedCaptor.getValue().pricingBusinessDate());
    }

    @Test
    void rejectsUnauthenticatedAndUnsupportedActorRoles() {
        var fixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);
        var system = new SystemActor("scheduler", new CorrelationId(UUID.randomUUID()));
        var admin = new Authenticated(fixture.actor.accountId(), AccountRole.ADMIN, fixture.actor.correlationId());
        var support = new Authenticated(fixture.actor.accountId(), AccountRole.SUPPORT, fixture.actor.correlationId());

        for (ActorContext invalid : new ActorContext[] {null, system, admin, support}) {
            var error = assertThrows(PaymentFailure.class, () -> fixture.service.inquire(command, invalid));
            assertEquals(Error.FORBIDDEN, error.error());
        }
        verifyNoInteractions(fixture.accounts, fixture.catalog, fixture.electroCo, fixture.fees, fixture.persistence);
    }

    @Test
    void rejectsAuthoritativeRoleMismatchAndUnknownAccount() {
        var fixture = new Fixture(AccountRole.AGENT, Duration.ofMinutes(5));
        var claimedCustomer = new Authenticated(
                fixture.actor.accountId(), AccountRole.CUSTOMER, fixture.actor.correlationId());
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);

        var mismatch = assertThrows(PaymentFailure.class, () -> fixture.service.inquire(command, claimedCustomer));
        assertEquals(Error.FORBIDDEN, mismatch.error());

        when(fixture.accounts.get(fixture.actor.accountId())).thenThrow(new NoSuchElementException("unknown"));
        var unknown = assertThrows(PaymentFailure.class, () -> fixture.service.inquire(command, fixture.actor));
        assertEquals(Error.FORBIDDEN, unknown.error());

        verifyNoInteractions(fixture.catalog, fixture.electroCo, fixture.fees, fixture.persistence);
    }

    @Test
    void mapsMissingOrInactiveServiceToNotFound() {
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);

        var unknownFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        when(unknownFixture.catalog.getService(SERVICE_ID)).thenThrow(new NoSuchElementException("Unknown"));
        assertEquals(Error.NOT_FOUND,
                assertThrows(PaymentFailure.class,
                        () -> unknownFixture.service.inquire(command, unknownFixture.actor)).error());
        verifyNoInteractions(unknownFixture.electroCo, unknownFixture.fees, unknownFixture.persistence);

        var inactiveServiceFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        when(inactiveServiceFixture.catalog.getService(SERVICE_ID))
                .thenThrow(new IllegalStateException("Biller service is inactive"));
        assertEquals(Error.NOT_FOUND,
                assertThrows(PaymentFailure.class,
                        () -> inactiveServiceFixture.service.inquire(command, inactiveServiceFixture.actor)).error());
        verifyNoInteractions(inactiveServiceFixture.electroCo,
                inactiveServiceFixture.fees, inactiveServiceFixture.persistence);

        var inactiveFlagFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        doReturn(new ServiceDefinition(SERVICE_ID, "ElectroCo", "electricity", false,
                List.of(new SubscriberField("meterNumber", true, 32))))
                .when(inactiveFlagFixture.catalog).getService(SERVICE_ID);
        assertEquals(Error.NOT_FOUND,
                assertThrows(PaymentFailure.class,
                        () -> inactiveFlagFixture.service.inquire(command, inactiveFlagFixture.actor)).error());
        verifyNoInteractions(inactiveFlagFixture.electroCo,
                inactiveFlagFixture.fees, inactiveFlagFixture.persistence);
    }

    @Test
    void rejectsInvalidSubscriberFieldsBeforeCallingProvider() {
        var fixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);
        doThrow(new IllegalArgumentException("Unknown subscriber field: extra"))
                .when(fixture.catalog).validateSubscriberFields(fixture.definition, SUBSCRIBER);

        assertThrows(IllegalArgumentException.class, () -> fixture.service.inquire(command, fixture.actor));
        verifyNoInteractions(fixture.electroCo, fixture.fees, fixture.persistence);
    }

    @Test
    void handlesMissingProviderAdapterSafely() {
        var fixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        var aquaDefinition = new ServiceDefinition(
                SERVICE_ID, "AquaCo", "water", true, List.of(new SubscriberField("accountNumber", true, 32)));
        when(fixture.catalog.getService(SERVICE_ID)).thenReturn(aquaDefinition);

        var result = fixture.service.inquire(new InquiryCommand(SERVICE_ID, SUBSCRIBER), fixture.actor);

        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"), result);
        verifyNoInteractions(fixture.electroCo, fixture.otherBiller, fixture.fees, fixture.persistence);
    }

    @Test
    void mapsRefusedAndUnavailableAndDoesNotRetry() {
        var fixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);

        when(fixture.electroCo.inquire(any())).thenReturn(new InquiryResult(
                InquiryKind.REFUSED, Optional.empty(),
                Optional.of(new ProviderEvidence("ev-refused")), "account-1234567890-secret"));
        assertEquals(new InquiryProblem(InquiryFailure.REFUSED, "bill-not-payable"),
                fixture.service.inquire(command, fixture.actor));

        when(fixture.electroCo.inquire(any())).thenReturn(new InquiryResult(
                InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(), "provider-unavailable"));
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                fixture.service.inquire(command, fixture.actor));

        when(fixture.electroCo.inquire(any())).thenReturn(null);
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                fixture.service.inquire(command, fixture.actor));

        when(fixture.electroCo.inquire(any())).thenThrow(new IllegalArgumentException("bad provider payload"));
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                fixture.service.inquire(command, fixture.actor));

        verify(fixture.electroCo, times(4)).inquire(any());
        verifyNoInteractions(fixture.fees, fixture.persistence);
    }

    @Test
    void rejectsInconsistentFeeQuoteWithoutPersisting() {
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);

        var wrongDateFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        var wrongDate = LocalDate.of(2026, 12, 9);
        when(wrongDateFixture.fees.quote(SERVICE_ID, egp("350.00"), CAIRO_DATE)).thenReturn(
                new FeeQuote(SERVICE_ID, wrongDate, egp("350.00"), egp("2.50"), egp("352.50"), "fee-rule:1"));
        assertThrows(IllegalStateException.class,
                () -> wrongDateFixture.service.inquire(command, wrongDateFixture.actor));
        verifyNoInteractions(wrongDateFixture.persistence);

        var wrongServiceFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        var otherService = new ServiceId(UUID.randomUUID());
        when(wrongServiceFixture.fees.quote(SERVICE_ID, egp("350.00"), CAIRO_DATE)).thenReturn(
                new FeeQuote(otherService, CAIRO_DATE, egp("350.00"), egp("2.50"), egp("352.50"), "fee-rule:1"));
        assertThrows(IllegalStateException.class,
                () -> wrongServiceFixture.service.inquire(command, wrongServiceFixture.actor));
        verifyNoInteractions(wrongServiceFixture.persistence);

        var wrongPrincipalFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        when(wrongPrincipalFixture.fees.quote(SERVICE_ID, egp("350.00"), CAIRO_DATE)).thenReturn(
                new FeeQuote(SERVICE_ID, CAIRO_DATE, egp("300.00"), egp("2.50"), egp("302.50"), "fee-rule:1"));
        assertThrows(IllegalStateException.class,
                () -> wrongPrincipalFixture.service.inquire(command, wrongPrincipalFixture.actor));
        verifyNoInteractions(wrongPrincipalFixture.persistence);
    }

    @Test
    void propagatesPricingAndPersistenceFailuresWithoutReturningQuote() {
        var command = new InquiryCommand(SERVICE_ID, SUBSCRIBER);

        var pricingFailureFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        when(pricingFailureFixture.fees.quote(SERVICE_ID, egp("350.00"), CAIRO_DATE))
                .thenThrow(new IllegalStateException("No active fee rule is configured for service"));
        assertThrows(IllegalStateException.class,
                () -> pricingFailureFixture.service.inquire(command, pricingFailureFixture.actor));
        verifyNoInteractions(pricingFailureFixture.persistence);

        var persistenceFailureFixture = new Fixture(AccountRole.CUSTOMER, Duration.ofMinutes(5));
        doThrow(new IllegalStateException("DB write failed")).when(persistenceFailureFixture.persistence).persist(any());
        assertThrows(IllegalStateException.class,
                () -> persistenceFailureFixture.service.inquire(command, persistenceFailureFixture.actor));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), EGP);
    }

    private static final class Fixture {
        private final AccountPort accounts = mock(AccountPort.class);
        private final CatalogPort catalog = mock(CatalogPort.class);
        private final FeePort fees = mock(FeePort.class);
        private final BillerAdapter electroCo = mock(BillerAdapter.class);
        private final BillerAdapter otherBiller = mock(BillerAdapter.class);
        private final PaymentQuotePersistence persistence = mock(PaymentQuotePersistence.class);
        private final Clock clock = mock(Clock.class);
        private final Authenticated actor;
        private final ServiceDefinition definition = new ServiceDefinition(
                SERVICE_ID, "ElectroCo", "electricity", true, List.of(new SubscriberField("meterNumber", true, 32)));
        private final PaymentInquiryService service;

        Fixture(AccountRole accountRole, Duration quoteLifetime) {
            actor = new Authenticated(
                    new AccountId(UUID.randomUUID()), accountRole, new CorrelationId(UUID.randomUUID()));
            when(clock.instant()).thenReturn(NOW);
            when(clock.getZone()).thenReturn(ZoneOffset.UTC);
            when(accounts.get(actor.accountId())).thenReturn(
                    new AccountView(actor.accountId(), accountRole, VerificationLevel.BASIC, Optional.empty()));
            when(catalog.getService(SERVICE_ID)).thenReturn(definition);
            when(catalog.getBillerId(SERVICE_ID)).thenReturn(BILLER_ID);
            when(electroCo.code()).thenReturn("ElectroCo");
            when(otherBiller.code()).thenReturn("OtherBiller");
            when(electroCo.inquire(any())).thenReturn(new InquiryResult(
                    InquiryKind.QUOTED, Optional.of(egp("350.00")),
                    Optional.of(new ProviderEvidence("ev-quote-1")), "quoted"));
            when(fees.quote(SERVICE_ID, egp("350.00"), CAIRO_DATE)).thenReturn(new FeeQuote(
                    SERVICE_ID, CAIRO_DATE, egp("350.00"), egp("2.50"), egp("352.50"), "fee-rule:1"));

            var router = new BillerAdapterRouter(List.of(electroCo, otherBiller));
            clearInvocations(electroCo, otherBiller);
            var properties = new PaymentQuoteProperties(quoteLifetime);
            service = new PaymentInquiryService(accounts, catalog, router, fees, persistence, clock, properties);
        }
    }
}
