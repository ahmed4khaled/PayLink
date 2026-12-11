package com.paylink.paylink.fees.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeePort.FeeQuote;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleRepository;
import com.paylink.paylink.fees.infrastructure.jpa.FeeTierRepository;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class FeePricingPersistenceIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 8);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private FeePricingService pricing;

    @Autowired
    private FeeRuleRepository feeRules;

    @Autowired
    private FeeTierRepository feeTiers;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void loadsFeeRulesFromPostgresAndQuotesThroughJpaRepositories() {
        var billerId = UUID.randomUUID();
        insertBiller(billerId);

        var fixedService = new ServiceId(insertService(billerId));
        var fixedRuleId = insertFeeRule(fixedService, "FIXED", "2.50", null, null);

        var percentageService = new ServiceId(insertService(billerId));
        var percentageRuleId = insertFeeRule(percentageService, "PERCENTAGE", null, "0.015", "1.00");

        var tieredService = new ServiceId(insertService(billerId));
        var tieredRuleId = insertFeeRule(tieredService, "TIERED", null, null, null);
        insertTier(tieredRuleId, "200.00", "2.00");
        insertTier(tieredRuleId, null, "4.00");

        var serviceWithoutRule = new ServiceId(insertService(billerId));

        assertQuote(pricing.quote(fixedService, money("100.00"), BUSINESS_DATE),
                fixedService, fixedRuleId, "2.50", "102.50");
        assertQuote(pricing.quote(percentageService, money("50.00"), BUSINESS_DATE),
                percentageService, percentageRuleId, "1.00", "51.00");
        assertQuote(pricing.quote(percentageService, money("200.00"), BUSINESS_DATE),
                percentageService, percentageRuleId, "3.00", "203.00");
        assertQuote(pricing.quote(tieredService, money("200.00"), BUSINESS_DATE),
                tieredService, tieredRuleId, "2.00", "202.00");
        assertQuote(pricing.quote(tieredService, money("200.01"), BUSINESS_DATE),
                tieredService, tieredRuleId, "4.00", "204.01");

        assertEquals(fixedRuleId,
                feeRules.findFirstByServiceIdAndActiveTrue(fixedService.value()).orElseThrow().getId());
        assertEquals(2, feeTiers.findAllByFeeRuleIdOrderByUpperBoundAsc(tieredRuleId).size());
        var missingRule = assertThrows(IllegalStateException.class,
                () -> pricing.quote(serviceWithoutRule, money("100.00"), BUSINESS_DATE));
        assertEquals("No active fee rule is configured for service", missingRule.getMessage());
    }

    @Test
    void waivesFeeForActiveBillerPromotionOnAnInteriorDate() {
        var billerId = UUID.randomUUID();
        insertBiller(billerId);
        var service = new ServiceId(insertService(billerId));
        var ruleId = insertFeeRule(service, "FIXED", "2.50", null, null);
        var promotionId = UUID.randomUUID();
        insertPromotion(promotionId, billerId, -1, 1, true);
        var principal = money("350.00");

        var acceptedQuote = pricing.quote(service, principal, BUSINESS_DATE);

        assertEquals(money("0.00"), acceptedQuote.fee());
        assertEquals(principal, acceptedQuote.total());
        assertEquals("promotion:" + promotionId, acceptedQuote.pricingEvidenceRef());

        jdbc.update("UPDATE promotions SET active = false WHERE promotion_id = ?", promotionId);
        var newQuote = pricing.quote(service, principal, BUSINESS_DATE);
        assertQuote(newQuote, service, ruleId, "2.50", "352.50");
        assertEquals(money("1.00"), pricing.calculateCommission(newQuote).amount());
        var acceptedCommission = pricing.calculateCommission(acceptedQuote);
        assertEquals(money("0.00"), acceptedCommission.amount());
        assertEquals("promotion:" + promotionId, acceptedCommission.pricingEvidenceRef());
    }

    @Test
    void includesStartDateAndUsesLowestUuidForOverlaps() {
        var billerId = UUID.randomUUID();
        insertBiller(billerId);
        var service = new ServiceId(insertService(billerId));
        insertFeeRule(service, "FIXED", "2.50", null, null);
        var principal = money("350.00");
        var higherId = UUID.fromString("80000000-0000-0000-0000-000000000001");
        var lowerId = UUID.fromString("10000000-0000-0000-0000-000000000001");
        insertPromotion(higherId, billerId, -3, 3, true);
        insertPromotion(lowerId, billerId, 0, 1, true);

        var onStart = pricing.quote(service, principal, BUSINESS_DATE);
        var onEnd = pricing.quote(service, principal, BUSINESS_DATE.plusDays(1));

        assertEquals("promotion:" + lowerId, onStart.pricingEvidenceRef());
        assertEquals(money("0.00"), onStart.fee());
        assertEquals("promotion:" + higherId, onEnd.pricingEvidenceRef());
        assertEquals(money("0.00"), onEnd.fee());
    }

    @ParameterizedTest(name = "{0} promotion retains the base quote")
    @CsvSource({
        "end date, -1, 0, true, true",
        "expired, -3, -1, true, true",
        "future, 1, 3, true, true",
        "inactive, -1, 1, false, true",
        "wrong biller, -1, 1, true, false",
        "empty window, 0, 0, true, true"
    })
    void retainsBasePricingForInapplicablePromotion(String scenario, int startOffset, int endOffset,
            boolean active, boolean sameBiller) {
        var billerId = UUID.randomUUID();
        insertBiller(billerId);
        var service = new ServiceId(insertService(billerId));
        var ruleId = insertFeeRule(service, "FIXED", "2.50", null, null);
        var promotionBiller = billerId;
        if (!sameBiller) {
            promotionBiller = UUID.randomUUID();
            insertBiller(promotionBiller);
        }
        insertPromotion(UUID.randomUUID(), promotionBiller, startOffset, endOffset, active);

        var quote = pricing.quote(service, money("350.00"), BUSINESS_DATE);

        assertQuote(quote, service, ruleId, "2.50", "352.50");
        assertEquals(money("1.00"), pricing.calculateCommission(quote).amount(), scenario);
    }

    @Test
    void stillRequiresAnActiveBaseRuleDuringPromotion() {
        var billerId = UUID.randomUUID();
        insertBiller(billerId);
        var service = new ServiceId(insertService(billerId));
        var ruleId = insertFeeRule(service, "FIXED", "2.50", null, null);
        jdbc.update("UPDATE fee_rules SET active = false WHERE fee_rule_id = ?", ruleId);
        insertPromotion(UUID.randomUUID(), billerId, -1, 1, true);

        var missingRule = assertThrows(IllegalStateException.class,
                () -> pricing.quote(service, money("350.00"), BUSINESS_DATE));

        assertEquals("No active fee rule is configured for service", missingRule.getMessage());
    }

    private void insertPromotion(UUID id, UUID billerId, int startOffset, int endOffset, boolean active) {
        jdbc.update("""
                INSERT INTO promotions (promotion_id, biller_id, starts_on, ends_on, active)
                VALUES (?, ?, ?, ?, ?)
                """, id, billerId, BUSINESS_DATE.plusDays(startOffset), BUSINESS_DATE.plusDays(endOffset), active);
    }

    private void insertBiller(UUID billerId) {
        jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, ?)",
                billerId, "fees-test-" + billerId, "Fees Test Biller");
    }

    private UUID insertService(UUID billerId) {
        var serviceId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name)
                VALUES (?, ?, ?, ?)
                """, serviceId, billerId, "service-" + serviceId, "Fees Test Service");
        return serviceId;
    }

    private UUID insertFeeRule(ServiceId serviceId, String kind, String fixedFee,
            String percentageRate, String minimumFee) {
        var feeRuleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO fee_rules
                    (fee_rule_id, service_id, kind, fixed_fee, percentage_rate, minimum_fee)
                VALUES (?, ?, ?, CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric))
                """, feeRuleId, serviceId.value(), kind, fixedFee, percentageRate, minimumFee);
        return feeRuleId;
    }

    private void insertTier(UUID feeRuleId, String upperBound, String fee) {
        jdbc.update("""
                INSERT INTO fee_tiers (fee_tier_id, fee_rule_id, upper_bound, fee)
                VALUES (?, ?, CAST(? AS numeric), CAST(? AS numeric))
                """, UUID.randomUUID(), feeRuleId, upperBound, fee);
    }

    private static void assertQuote(FeeQuote quote, ServiceId expectedService,
            UUID expectedRuleId, String expectedFee, String expectedTotal) {
        assertEquals(expectedService, quote.serviceId());
        assertEquals(new BigDecimal(expectedFee), quote.fee().amount());
        assertEquals(EGP, quote.fee().currency());
        assertEquals(new BigDecimal(expectedTotal), quote.total().amount());
        assertEquals(EGP, quote.total().currency());
        assertEquals("fee-rule:" + expectedRuleId, quote.pricingEvidenceRef());
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
