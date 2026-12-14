package com.paylink.paylink.payments.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeePort;
import com.paylink.paylink.fees.api.FeePort.FeeQuote;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryProblem;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteView;
import com.paylink.paylink.payments.configuration.PaymentQuoteProperties;
import com.paylink.paylink.payments.domain.PaymentQuotePersistence;
import com.paylink.paylink.payments.domain.PaymentQuotePersistence.NewQuote;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production bill inquiry and immutable quote creation slice.
 *
 * <p>Provider inquiries execute outside database transactions and financial locks. A single post-inquiry
 * UTC instant truncated to microseconds fixes the Africa/Cairo pricing business date, quote creation
 * timestamp, and derived expiration instant so pricing and quote persistence cannot span Cairo midnight.
 */
@Service
public class PaymentInquiryService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Cairo");
    private static final String DEFAULT_REFUSED_CODE = "inquiry-refused";
    private static final String DEFAULT_UNAVAILABLE_CODE = "provider-unavailable";
    private static final String INVALID_PROVIDER_RESPONSE_CODE = "invalid-provider-response";

    private final AccountPort accounts;
    private final CatalogPort catalog;
    private final BillerAdapterRouter router;
    private final FeePort fees;
    private final PaymentQuotePersistence persistence;
    private final Clock clock;
    private final PaymentQuoteProperties properties;

    PaymentInquiryService(AccountPort accounts, CatalogPort catalog, BillerAdapterRouter router,
            FeePort fees, PaymentQuotePersistence persistence, Clock clock, PaymentQuoteProperties properties) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.router = Objects.requireNonNull(router, "router");
        this.fees = Objects.requireNonNull(fees, "fees");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Transactional(propagation = Propagation.NEVER)
    public QuoteView inquire(InquiryCommand command, ActorContext actor) {
        Objects.requireNonNull(command, "Inquiry command is required");
        var payer = requireAuthorizedPayer(actor);
        var service = resolveEligibleService(command.serviceId());
        catalog.validateSubscriberFields(service, command.subscriberFields());
        var billerId = resolveBillerId(service.serviceId());

        var adapter = router.find(service.billerCode());
        if (adapter.isEmpty()) {
            return new InquiryProblem(InquiryFailure.UNAVAILABLE, DEFAULT_UNAVAILABLE_CODE);
        }

        var inquiry = new BillInquiry(
                service.providerServiceCode(), command.subscriberFields(), payer.correlationId());
        var outcome = invokeProvider(adapter.get(), inquiry);
        if (outcome instanceof InquiryProblem problem) {
            return problem;
        }
        var quoted = (QuotedOutcome) outcome;

        var createdAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var pricingDate = LocalDate.ofInstant(createdAt, BUSINESS_ZONE);
        var expiresAt = createdAt.plus(properties.quoteLifetime()).truncatedTo(ChronoUnit.MICROS);
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalStateException("Quote expiry must be after creation");
        }

        var feeQuote = fees.quote(service.serviceId(), quoted.principal(), pricingDate);
        validateFeeQuote(feeQuote, service.serviceId(), pricingDate, quoted.principal());

        var quoteId = new QuoteId(UUID.randomUUID());
        persistence.persist(new NewQuote(
                quoteId,
                payer.accountId(),
                service.serviceId(),
                billerId,
                service.billerCode(),
                service.providerServiceCode(),
                command.subscriberFields(),
                feeQuote.principal(),
                feeQuote.fee(),
                feeQuote.total(),
                feeQuote.businessDate(),
                feeQuote.pricingEvidenceRef(),
                quoted.evidence().reference(),
                createdAt,
                expiresAt));

        return new OfferedQuote(
                quoteId,
                service.serviceId(),
                feeQuote.principal(),
                feeQuote.fee(),
                feeQuote.total(),
                expiresAt);
    }

    private Authenticated requireAuthorizedPayer(ActorContext actor) {
        if (!(actor instanceof Authenticated payer) || !isEligibleRole(payer.role())) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        try {
            var authoritative = accounts.get(payer.accountId());
            if (authoritative == null
                    || !authoritative.accountId().equals(payer.accountId())
                    || authoritative.role() != payer.role()
                    || !isEligibleRole(authoritative.role())) {
                throw new PaymentFailure(Error.FORBIDDEN);
            }
            return payer;
        } catch (NoSuchElementException missingAccount) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
    }

    private static boolean isEligibleRole(AccountRole role) {
        return role == AccountRole.CUSTOMER || role == AccountRole.AGENT;
    }

    private ServiceDefinition resolveEligibleService(ServiceId serviceId) {
        final ServiceDefinition service;
        try {
            service = catalog.getService(serviceId);
        } catch (NoSuchElementException missing) {
            throw new PaymentFailure(Error.NOT_FOUND);
        } catch (IllegalStateException stateFailure) {
            if (isInactiveState(stateFailure)) {
                throw new PaymentFailure(Error.NOT_FOUND);
            }
            throw stateFailure;
        }
        if (service == null || !service.active()) {
            throw new PaymentFailure(Error.NOT_FOUND);
        }
        return service;
    }

    private static boolean isInactiveState(IllegalStateException exception) {
        var message = exception.getMessage();
        return message != null && message.toLowerCase(Locale.ROOT).contains("inactive");
    }

    private UUID resolveBillerId(ServiceId serviceId) {
        try {
            var billerId = catalog.getBillerId(serviceId);
            ContractValues.id(billerId);
            return billerId;
        } catch (NoSuchElementException missing) {
            throw new PaymentFailure(Error.NOT_FOUND);
        }
    }

    private Object invokeProvider(BillerAdapter adapter, BillInquiry inquiry) {
        final InquiryResult result;
        try {
            result = adapter.inquire(inquiry);
        } catch (IllegalArgumentException invalidPayload) {
            return new InquiryProblem(InquiryFailure.UNAVAILABLE, INVALID_PROVIDER_RESPONSE_CODE);
        } catch (RuntimeException unavailable) {
            return new InquiryProblem(InquiryFailure.UNAVAILABLE, DEFAULT_UNAVAILABLE_CODE);
        }
        if (result == null || result.kind() == null) {
            return new InquiryProblem(InquiryFailure.UNAVAILABLE, INVALID_PROVIDER_RESPONSE_CODE);
        }
        return switch (result.kind()) {
            case REFUSED -> new InquiryProblem(
                    InquiryFailure.REFUSED, safeReasonCode(result.reasonCode(), DEFAULT_REFUSED_CODE));
            case UNAVAILABLE -> new InquiryProblem(
                    InquiryFailure.UNAVAILABLE, safeReasonCode(result.reasonCode(), DEFAULT_UNAVAILABLE_CODE));
            case QUOTED -> validateQuotedResult(result);
        };
    }

    private Object validateQuotedResult(InquiryResult result) {
        var principalOpt = result.principal();
        var evidenceOpt = result.evidence();
        if (principalOpt == null || principalOpt.isEmpty() || evidenceOpt == null || evidenceOpt.isEmpty()) {
            return new InquiryProblem(InquiryFailure.UNAVAILABLE, INVALID_PROVIDER_RESPONSE_CODE);
        }
        try {
            var principal = principalOpt.get();
            var evidence = evidenceOpt.get();
            ContractValues.positiveEgp(principal);
            ContractValues.token(evidence.reference(), 128);
            return new QuotedOutcome(principal, evidence);
        } catch (RuntimeException invalidQuoteData) {
            return new InquiryProblem(InquiryFailure.UNAVAILABLE, INVALID_PROVIDER_RESPONSE_CODE);
        }
    }

    private static String safeReasonCode(String reasonCode, String fallback) {
        try {
            ContractValues.token(reasonCode, 64);
            return reasonCode;
        } catch (RuntimeException invalid) {
            return fallback;
        }
    }

    private static void validateFeeQuote(FeeQuote feeQuote, ServiceId expectedService,
            LocalDate expectedBusinessDate, Money expectedPrincipal) {
        if (feeQuote == null
                || !expectedService.equals(feeQuote.serviceId())
                || !expectedBusinessDate.equals(feeQuote.businessDate())
                || !expectedPrincipal.currency().equals(feeQuote.principal().currency())
                || expectedPrincipal.amount().compareTo(feeQuote.principal().amount()) != 0) {
            throw new IllegalStateException("Fee quote does not match requested service, date, or principal");
        }
        ContractValues.total(feeQuote.principal(), feeQuote.fee(), feeQuote.total());
        ContractValues.token(feeQuote.pricingEvidenceRef(), 128);
    }

    private record QuotedOutcome(Money principal, ProviderEvidence evidence) {
    }
}
