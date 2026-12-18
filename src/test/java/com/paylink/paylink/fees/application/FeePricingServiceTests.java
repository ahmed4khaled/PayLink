package com.paylink.paylink.fees.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeePort.CommissionPlan;
import com.paylink.paylink.fees.api.FeePort.FeeQuote;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleEntity;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleRepository;
import com.paylink.paylink.fees.infrastructure.jpa.FeeTierRepository;
import com.paylink.paylink.fees.infrastructure.jpa.PromotionEntity;
import com.paylink.paylink.fees.infrastructure.jpa.PromotionRepository;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;

class FeePricingServiceTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final ServiceId SERVICE_ID = new ServiceId(
            UUID.fromString("00000000-0000-0000-0000-000000000007"));
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 8);

    @Test
    void rejectsUnknownServiceWithoutAnActivePricingRule() {
        var missingRule = mock(FeeRuleRepository.class);
        when(missingRule.findFirstByServiceIdAndActiveTrue(SERVICE_ID.value())).thenReturn(Optional.empty());
        var noTiers = mock(FeeTierRepository.class);
        var pricing = new FeePricingService(() -> missingRule, () -> noTiers, () -> null, mock(CatalogPort.class));
        var principal = money("100.00");

        assertThrows(IllegalStateException.class,
                () -> pricing.quote(SERVICE_ID, principal, BUSINESS_DATE));
    }

    @Test
    void quotesZeroFeeAndUsesPromotionEvidenceForCommission() {
        var catalog = mock(CatalogPort.class);
        var billerId = UUID.randomUUID();
        var promotionId = UUID.randomUUID();
        var promotion = mock(PromotionEntity.class);
        when(promotion.getId()).thenReturn(promotionId);
        when(catalog.getBillerId(SERVICE_ID)).thenReturn(billerId);
        var rules = mock(FeeRuleRepository.class);
        when(rules.findFirstByServiceIdAndActiveTrue(SERVICE_ID.value()))
                .thenReturn(Optional.of(mock(FeeRuleEntity.class)));
        PromotionRepository promotions = (actualBiller, latestStart, earliestEndExclusive) -> {
            assertEquals(billerId, actualBiller);
            assertEquals(BUSINESS_DATE, latestStart);
            assertEquals(BUSINESS_DATE, earliestEndExclusive);
            return Optional.of(promotion);
        };
        var pricing = new FeePricingService(() -> rules, () -> null, () -> promotions, catalog);
        var principal = money("350.00");

        var quote = pricing.quote(SERVICE_ID, principal, BUSINESS_DATE);

        assertEquals(new FeeQuote(SERVICE_ID, BUSINESS_DATE, principal, money("0.00"), principal,
                "promotion:" + promotionId), quote);
        assertEquals(new CommissionPlan(money("0.00"), "promotion:" + promotionId),
                pricing.calculateCommission(quote));
    }

    @Test
    void calculatesFortyPercentFromFeeRatherThanPrincipalOrTotal() {
        var plan = pricing().calculateCommission(quote("350.00", "2.50", "352.50", "fee-rule:accepted"));

        assertEquals(new BigDecimal("1.00"), plan.amount().amount());
        assertEquals(EGP, plan.amount().currency());
    }

    @Test
    void roundsCommissionHalfUpToTwoDecimalPlaces() {
        var plan = pricing().calculateCommission(quote("100.00", "0.04", "100.04", "fee-rule:rounding"));
        var halfCentTie = FeePricingService.calculateCommissionAmount(new BigDecimal("0.3125"));

        assertEquals(new BigDecimal("0.02"), plan.amount().amount());
        assertEquals(2, plan.amount().amount().scale());
        assertEquals(new BigDecimal("0.13"), halfCentTie);
        assertEquals(2, halfCentTie.scale());
    }

    @Test
    void returnsAValidZeroCommissionForZeroServiceFee() {
        var plan = pricing().calculateCommission(quote("100.00", "0.00", "100.00", "fee-rule:zero"));

        assertEquals(new BigDecimal("0.00"), plan.amount().amount());
        assertEquals(EGP, plan.amount().currency());
    }

    @Test
    void preservesFeeQuotePricingEvidenceReference() {
        var plan = pricing().calculateCommission(quote("50.00", "1.00", "51.00", "fee-rule:mobile-v1"));

        assertEquals("fee-rule:mobile-v1", plan.pricingEvidenceRef());
    }

    @Test
    void rejectsNullFeeQuote() {
        assertThrows(NullPointerException.class, () -> pricing().calculateCommission(null));
    }

    private static FeePricingService pricing() {
        return new FeePricingService(() -> null, () -> null, () -> null, mock(CatalogPort.class));
    }

    private static FeeQuote quote(String principal, String fee, String total, String evidence) {
        return new FeeQuote(SERVICE_ID, BUSINESS_DATE, money(principal), money(fee), money(total), evidence);
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
