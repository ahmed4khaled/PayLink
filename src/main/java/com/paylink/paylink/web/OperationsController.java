package com.paylink.paylink.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogAdminPort;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.BillerSummary;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceDetails;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeeConfigurationPort;
import com.paylink.paylink.fees.api.FeeConfigurationPort.FeeKind;
import com.paylink.paylink.fees.api.FeeConfigurationPort.TierChange;
import com.paylink.paylink.fees.application.PromotionConfigurationService;
import com.paylink.paylink.fraud.api.LimitConfigurationPort;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.LimitConfiguration;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.Update;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.application.CardFundingService;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class OperationsController {
    private final CatalogAdminPort catalog;
    private final FeeConfigurationPort fees;
    private final CardFundingService funding;

    private final PromotionConfigurationService promotions;
    private final LimitConfigurationPort limits;

    public OperationsController(CatalogAdminPort catalog, FeeConfigurationPort fees, CardFundingService funding,
            PromotionConfigurationService promotions, LimitConfigurationPort limits) {
        this.promotions = promotions;
        this.limits = limits;
        this.catalog = catalog;
        this.fees = fees;
        this.funding = funding;
    }

    @PostMapping("/admin/billers")
    public BillerSummary createBiller(@RequestBody CatalogAdminPort.BillerChange request) {
        return catalog.createBiller(request, AuthenticatedSessionContext.actor());
    }

    @PostMapping("/admin/billers/{id}")
    public BillerSummary editBiller(@PathVariable UUID id, @RequestBody CatalogAdminPort.BillerChange request) {
        return catalog.updateBiller(id, request, AuthenticatedSessionContext.actor());
    }

    @PostMapping("/admin/billers/{id}/activation")
    public BillerSummary activateBiller(@PathVariable UUID id, @Valid @RequestBody Activation request) {
        return catalog.setBillerActive(id, request.active(), AuthenticatedSessionContext.actor());
    }

    @PostMapping("/admin/services")
    public ServiceDetails createService(@RequestBody CatalogAdminPort.ServiceChange request) {
        return catalog.createService(request, AuthenticatedSessionContext.actor());
    }

    @PostMapping("/admin/services/{id}")
    public ServiceDetails editService(@PathVariable UUID id, @RequestBody CatalogAdminPort.ServiceChange request) {
        return catalog.updateService(id, request, AuthenticatedSessionContext.actor());
    }

    @PostMapping("/admin/services/{id}/activation")
    public ServiceDetails activateService(@PathVariable UUID id, @Valid @RequestBody Activation request) {
        return catalog.setServiceActive(id, request.active(), AuthenticatedSessionContext.actor());
    }

    @PostMapping("/admin/services/{id}/fee-rules")
    public RuleResponse changeFee(@PathVariable UUID id, @Valid @RequestBody Rule request) {
        var change = new FeeConfigurationPort.RuleChange(new ServiceId(id),
                Optional.ofNullable(request.expectedActiveRuleId()),
                request.kind(), Optional.ofNullable(request.fixedFee()), Optional.ofNullable(request.percentageRate()),
                Optional.ofNullable(request.minimumFee()), request.tiers());
        var updated = fees.configureRule(change, AuthenticatedSessionContext.actor());
        return new RuleResponse(updated.ruleId(), id, updated.kind());
    }

    @PostMapping({"/admin/billers/{id}/promotions", "/admin/billers/{id}/promotions/{promotionId}"})
    public PromotionResult promotion(@PathVariable UUID id, @PathVariable Optional<UUID> promotionId,
            @Valid @RequestBody Promotion request) {
        return new PromotionResult(promotions.configure(id, promotionId, request.startsOn(), request.endsOn(),
                request.active(), AuthenticatedSessionContext.actor()));
    }

    @GetMapping("/admin/payment-limits")
    public LimitsResponse paymentLimits() {
        return LimitsResponse.from(limits.current());
    }

    @PostMapping("/admin/payment-limits")
    public LimitsResponse updatePaymentLimits(@Valid @RequestBody LimitsRequest request) {
        var updated = limits.update(new Update(request.expectedVersion(), money(request.basicDailyLimit()),
                money(request.verifiedDailyLimit()), money(request.singleMinimum()), money(request.singleMaximum())),
                AuthenticatedSessionContext.actor());
        return LimitsResponse.from(updated);
    }

    public record Promotion(@NotNull LocalDate startsOn, @NotNull LocalDate endsOn, @NotNull Boolean active) { }
    public record PromotionResult(UUID promotionId) { }

    public record LimitsRequest(@jakarta.validation.constraints.Positive long expectedVersion,
            @NotBlank @Pattern(regexp = "[0-9]{1,16}([.][0-9]{1,2})?") String basicDailyLimit,
            @NotBlank @Pattern(regexp = "[0-9]{1,16}([.][0-9]{1,2})?") String verifiedDailyLimit,
            @NotBlank @Pattern(regexp = "[0-9]{1,16}([.][0-9]{1,2})?") String singleMinimum,
            @NotBlank @Pattern(regexp = "[0-9]{1,16}([.][0-9]{1,2})?") String singleMaximum) { }

    public record LimitsResponse(long version, String basicDailyLimit, String verifiedDailyLimit,
            String singleMinimum, String singleMaximum) {
        static LimitsResponse from(LimitConfiguration config) {
            return new LimitsResponse(config.version(), config.basicDailyLimit().amount().toPlainString(),
                    config.verifiedDailyLimit().amount().toPlainString(),
                    config.singleMinimum().amount().toPlainString(),
                    config.singleMaximum().amount().toPlainString());
        }
    }

    @PostMapping("/wallet/card-top-ups")
    public FundingResponse fund(@Valid @RequestBody Funding request) {
        var actor = AuthenticatedSessionContext.actor();
        var amount = new Money(new BigDecimal(request.amount()), Currency.getInstance("EGP"));
        var result = funding.topUp(actor.accountId(), amount, request.idempotencyKey(),
                request.syntheticCardReference(), actor);
        return new FundingResponse(result.topUpId(), result.status().name(), result.replay());
    }

    public record Activation(@NotNull Boolean active) { }
    public record Rule(UUID expectedActiveRuleId, @NotNull FeeKind kind, BigDecimal fixedFee,
            BigDecimal percentageRate, BigDecimal minimumFee, @NotNull List<@NotNull TierChange> tiers) { }
    public record RuleResponse(UUID ruleId, UUID serviceId, FeeKind kind) { }
    public record Funding(@NotBlank @Pattern(regexp = "[0-9]{1,16}([.][0-9]{1,2})?") String amount,
            @NotBlank String idempotencyKey, @NotBlank String syntheticCardReference) { }
    public record FundingResponse(UUID topUpId, String status, boolean replay) { }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), Currency.getInstance("EGP"));
    }
}
