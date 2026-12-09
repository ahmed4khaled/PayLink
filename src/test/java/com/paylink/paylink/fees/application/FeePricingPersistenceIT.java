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
