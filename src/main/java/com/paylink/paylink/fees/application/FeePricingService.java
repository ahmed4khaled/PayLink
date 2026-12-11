package com.paylink.paylink.fees.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Objects;
import java.util.function.Supplier;

import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeePort;
import com.paylink.paylink.fees.domain.FeeRule;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleEntity;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleRepository;
import com.paylink.paylink.fees.infrastructure.jpa.FeeTierRepository;
import com.paylink.paylink.fees.infrastructure.jpa.PromotionRepository;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

/** Quotes an active service fee rule with any applicable biller waiver. */
@Service
public class FeePricingService implements FeePort {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final Money ZERO_FEE = new Money(new BigDecimal("0.00"), EGP);
    private static final BigDecimal COMMISSION_RATE = new BigDecimal("0.40");

    private final Supplier<FeeRuleRepository> rules;
    private final Supplier<FeeTierRepository> tiers;
    private final Supplier<PromotionRepository> promotions;
    private final CatalogPort catalog;

    @Autowired
    public FeePricingService(ObjectProvider<FeeRuleRepository> rules, ObjectProvider<FeeTierRepository> tiers,
            ObjectProvider<PromotionRepository> promotions, CatalogPort catalog) {
        this(rules::getIfAvailable, tiers::getIfAvailable, promotions::getIfAvailable, catalog);
    }

    FeePricingService(Supplier<FeeRuleRepository> rules, Supplier<FeeTierRepository> tiers,
            Supplier<PromotionRepository> promotions, CatalogPort catalog) {
        this.rules = rules;
        this.tiers = tiers;
        this.promotions = promotions;
        this.catalog = catalog;
    }

    @Override
    @Transactional(readOnly = true)
    public FeeQuote quote(ServiceId serviceId, Money principal, LocalDate businessDate) {
        Objects.requireNonNull(serviceId);
        Objects.requireNonNull(businessDate);
        ContractValues.positiveEgp(principal);
        var ruleRepository = rules.get();
        if (ruleRepository == null) {
            throw new IllegalStateException("Fee rule persistence is not configured");
        }
        var entity = ruleRepository.findFirstByServiceIdAndActiveTrue(serviceId.value())
                .orElseThrow(() -> new IllegalStateException("No active fee rule is configured for service"));
        var promotionRepository = promotions.get();
        if (promotionRepository == null) {
            throw new IllegalStateException("Promotion persistence is not configured");
        }
        var billerId = catalog.getBillerId(serviceId);
        var promotion = promotionRepository
                .findFirstByBillerIdAndActiveTrueAndStartsOnLessThanEqualAndEndsOnGreaterThanOrderByIdAsc(
                        billerId, businessDate, businessDate);
        if (promotion.isPresent()) {
            return new FeeQuote(serviceId, businessDate, principal, ZERO_FEE, principal,
                    "promotion:" + promotion.orElseThrow().getId());
        }
        var rule = toRule(entity);
        var fee = rule.calculate(principal);
        var total = principal.add(fee);
        ContractValues.total(principal, fee, total);
        return new FeeQuote(serviceId, businessDate, principal, fee, total,
                "fee-rule:" + entity.getId());
    }

    /** Calculates the commission amount only; Payment decides eligibility and Wallet posts it. */
    @Override
    public CommissionPlan calculateCommission(FeeQuote acceptedFeeQuote) {
        Objects.requireNonNull(acceptedFeeQuote);
        var commissionAmount = calculateCommissionAmount(acceptedFeeQuote.fee().amount());
        var commission = new Money(commissionAmount, acceptedFeeQuote.fee().currency());
        return new CommissionPlan(commission, acceptedFeeQuote.pricingEvidenceRef());
    }

    static BigDecimal calculateCommissionAmount(BigDecimal feeAmount) {
        return Objects.requireNonNull(feeAmount)
                .multiply(COMMISSION_RATE)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private FeeRule toRule(FeeRuleEntity entity) {
        var evidence = "fee-rule:" + entity.getId();
        return switch (entity.getKind()) {
            case "FIXED" -> new FeeRule.Fixed(money(entity.getFixedFee()), evidence);
            case "PERCENTAGE" -> new FeeRule.Percentage(entity.getPercentageRate(),
                    money(entity.getMinimumFee()), evidence);
            case "TIERED" -> {
                var configuredTiers = tierRepository()
                        .findAllByFeeRuleIdOrderByUpperBoundAsc(entity.getId()).stream()
                        .map(tier -> new FeeRule.Tier(java.util.Optional.ofNullable(tier.getUpperBound()),
                                money(tier.getFee())))
                        .toList();
                yield new FeeRule.Tiered(configuredTiers, evidence);
            }
            default -> throw new IllegalStateException("Unsupported fee rule kind: " + entity.getKind());
        };
    }

    private static Money money(BigDecimal amount) {
        if (amount == null) {
            throw new IllegalStateException("Active fee rule is missing a required amount");
        }
        return new Money(amount, EGP);
    }

    private FeeTierRepository tierRepository() {
        var repository = tiers.get();
        if (repository == null) {
            throw new IllegalStateException("Fee tier persistence is not configured");
        }
        return repository;
    }
}
