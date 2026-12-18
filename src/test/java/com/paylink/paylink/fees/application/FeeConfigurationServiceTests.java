package com.paylink.paylink.fees.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeeConfigurationPort;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleEntity;
import com.paylink.paylink.fees.infrastructure.jpa.FeeConfigurationLock;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleRepository;
import com.paylink.paylink.fees.infrastructure.jpa.FeeTierRepository;
import com.paylink.paylink.fees.application.FeeConfigurationConflictException;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;

class FeeConfigurationServiceTests {
    private static final ServiceId SERVICE_ID = new ServiceId(
            UUID.fromString("10000000-0000-0000-0000-000000000001"));
    private static final ActorContext.Authenticated ADMIN = new ActorContext.Authenticated(
            new AccountId(UUID.fromString("20000000-0000-0000-0000-000000000002")), AccountRole.ADMIN,
            new CorrelationId(UUID.fromString("30000000-0000-0000-0000-000000000003")));

    @Test
    void replacesActiveRuleWithNewIdentityAndAuditsConfiguration() {
        var oldRule = mock(FeeRuleEntity.class);
        var oldRuleId = UUID.randomUUID();
        when(oldRule.getId()).thenReturn(oldRuleId);
        var rules = mock(FeeRuleRepository.class);
        when(rules.findActiveForUpdate(SERVICE_ID.value())).thenReturn(Optional.of(oldRule));
        when(rules.save(any())).thenAnswer(call -> call.getArgument(0));
        var tiers = mock(FeeTierRepository.class);
        when(tiers.saveAll(any())).thenAnswer(call -> call.getArgument(0));
        var catalog = mock(CatalogPort.class);
        when(catalog.getService(SERVICE_ID)).thenReturn(new ServiceDefinition(SERVICE_ID, "electric",
                "residential", true, List.of(new CatalogPort.SubscriberField("account", true, 32))));
        var audit = mock(AuditPort.class);
        var configuration = configuration(rules, tiers, catalog, audit);
        var change = new FeeConfigurationPort.RuleChange(SERVICE_ID, Optional.of(oldRuleId),
                FeeConfigurationPort.FeeKind.PERCENTAGE, Optional.empty(), Optional.of(new BigDecimal("0.015")),
                Optional.of(new BigDecimal("1.00")), List.of());

        var result = configuration.configureRule(change, ADMIN);

        assertEquals(FeeConfigurationPort.FeeKind.PERCENTAGE, result.kind());
        verify(oldRule).setActive(false);
        verify(rules).saveAndFlush(oldRule);
        verify(tiers).saveAll(any());
        verify(audit).append(any());
    }

    @Test
    void rejectsInvalidTierRulesBeforeDeactivatingCurrentRule() {
        var oldRule = mock(FeeRuleEntity.class);
        var rules = mock(FeeRuleRepository.class);
        when(rules.findActiveForUpdate(SERVICE_ID.value())).thenReturn(Optional.of(oldRule));
        var configuration = configuration(rules, mock(FeeTierRepository.class), mock(CatalogPort.class),
                mock(AuditPort.class));
        var change = new FeeConfigurationPort.RuleChange(SERVICE_ID, Optional.empty(), FeeConfigurationPort.FeeKind.TIERED,
                Optional.empty(), Optional.empty(), Optional.empty(), List.of(
                        new FeeConfigurationPort.TierChange(Optional.of(new BigDecimal("200.00")),
                                new BigDecimal("4.00")),
                        new FeeConfigurationPort.TierChange(Optional.of(new BigDecimal("200.00")),
                                new BigDecimal("2.00"))));

        assertThrows(IllegalArgumentException.class, () -> configuration.configureRule(change, ADMIN));

        verify(oldRule, never()).setActive(false);
        verify(rules, never()).save(any());
    }

    @Test
    void rejectsNonAdminFeeConfiguration() {
        var rules = mock(FeeRuleRepository.class);
        var configuration = configuration(rules, mock(FeeTierRepository.class), mock(CatalogPort.class),
                mock(AuditPort.class));
        var customer = new ActorContext.Authenticated(ADMIN.accountId(), AccountRole.CUSTOMER,
                ADMIN.correlationId());
        var change = new FeeConfigurationPort.RuleChange(SERVICE_ID, Optional.empty(), FeeConfigurationPort.FeeKind.FIXED,
                Optional.of(new BigDecimal("2.50")), Optional.empty(), Optional.empty(), List.of());

        assertThrows(SecurityException.class, () -> configuration.configureRule(change, customer));

        verify(rules, never()).save(any());
    }

    @Test
    void rejectsAStaleExpectedRuleWithoutDeactivatingTheCurrentRule() {
        var current = mock(FeeRuleEntity.class);
        when(current.getId()).thenReturn(UUID.randomUUID());
        var rules = mock(FeeRuleRepository.class);
        when(rules.findActiveForUpdate(SERVICE_ID.value())).thenReturn(Optional.of(current));
        var catalog = mock(CatalogPort.class);
        when(catalog.getService(SERVICE_ID)).thenReturn(new ServiceDefinition(SERVICE_ID, "electric",
                "residential", true, List.of()));
        var configuration = configuration(rules, mock(FeeTierRepository.class), catalog, mock(AuditPort.class));
        var change = new FeeConfigurationPort.RuleChange(SERVICE_ID, Optional.of(UUID.randomUUID()),
                FeeConfigurationPort.FeeKind.FIXED, Optional.of(new BigDecimal("2.50")), Optional.empty(),
                Optional.empty(), List.of());

        assertThrows(FeeConfigurationConflictException.class, () -> configuration.configureRule(change, ADMIN));

        verify(current, never()).setActive(false);
        verify(rules, never()).save(any());
    }

    private static FeeConfigurationService configuration(FeeRuleRepository rules, FeeTierRepository tiers,
            CatalogPort catalog, AuditPort audit) {
        return new FeeConfigurationService(rules, tiers, mock(FeeConfigurationLock.class), catalog, audit);
    }
}
