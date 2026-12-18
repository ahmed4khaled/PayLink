package com.paylink.paylink.fees.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.fees.api.FeeConfigurationPort;
import com.paylink.paylink.fees.api.FeeConfigurationPort.FeeRuleView;
import com.paylink.paylink.fees.api.FeeConfigurationPort.RuleChange;
import com.paylink.paylink.fees.domain.FeeRule;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleEntity;
import com.paylink.paylink.fees.infrastructure.jpa.FeeRuleRepository;
import com.paylink.paylink.fees.infrastructure.jpa.FeeConfigurationLock;
import com.paylink.paylink.fees.infrastructure.jpa.FeeTierEntity;
import com.paylink.paylink.fees.infrastructure.jpa.FeeTierRepository;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Replaces a base rule atomically so accepted quote evidence keeps its immutable rule identifier. */
@Service
public class FeeConfigurationService implements FeeConfigurationPort {
    private static final Currency EGP = Currency.getInstance("EGP");

    private final FeeRuleRepository rules;
    private final FeeConfigurationLock configurationLock;
    private final FeeTierRepository tiers;
    private final CatalogPort catalog;
    private final AuditPort audit;
    private final Clock clock;

    @Autowired
    public FeeConfigurationService(FeeRuleRepository rules, FeeTierRepository tiers,
            FeeConfigurationLock configurationLock,
            CatalogPort catalog, AuditPort audit) {
        this(rules, tiers, configurationLock, catalog, audit, Clock.systemUTC());
    }

    FeeConfigurationService(FeeRuleRepository rules, FeeTierRepository tiers, FeeConfigurationLock configurationLock,
            CatalogPort catalog,
            AuditPort audit, Clock clock) {
        this.rules = Objects.requireNonNull(rules);
        this.configurationLock = Objects.requireNonNull(configurationLock);
        this.tiers = Objects.requireNonNull(tiers);
        this.catalog = Objects.requireNonNull(catalog);
        this.audit = Objects.requireNonNull(audit);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    @Transactional
    public FeeRuleView configureRule(RuleChange change, ActorContext actor) {
        requireAdmin(actor);
        Objects.requireNonNull(change);
        catalog.getService(change.serviceId());
        var ruleId = UUID.randomUUID();
        toDomain(change, "fee-rule:" + ruleId);
        configurationLock.lockService(change.serviceId().value());
        var previous = rules.findActiveForUpdate(change.serviceId().value());
        if (!previous.map(FeeRuleEntity::getId).equals(change.expectedActiveRuleId())) {
            throw new FeeConfigurationConflictException();
        }
        previous.ifPresent(rule -> {
            rule.setActive(false);
            rules.saveAndFlush(rule);
        });
        var entity = FeeRuleEntity.create(ruleId, change.serviceId().value(), change.kind().name(),
                change.fixedFee().orElse(null), change.percentageRate().orElse(null),
                change.minimumFee().orElse(null));
        rules.save(entity);
        var storedTiers = change.tiers().stream()
                .map(tier -> FeeTierEntity.create(UUID.randomUUID(), ruleId, tier.upperBound().orElse(null),
                        tier.fee()))
                .toList();
        tiers.saveAll(storedTiers);
        audit.append(new AuditFact(UUID.randomUUID(), actor, "fees.rule.configured", "admin.fees.change",
                clock.instant(), "fees", "fee-rule:" + ruleId, java.util.Optional.empty()));
        return new FeeRuleView(ruleId, change.serviceId(), change.kind());
    }

    private static FeeRule toDomain(RuleChange change, String evidence) {
        return switch (change.kind()) {
            case FIXED -> {
                requireShape(change, true, false, false, false);
                yield new FeeRule.Fixed(money(change.fixedFee().orElseThrow()), evidence);
            }
            case PERCENTAGE -> {
                requireShape(change, false, true, true, false);
                var rate = change.percentageRate().orElseThrow();
                if (rate.scale() > 8 || rate.precision() > 12) {
                    throw new IllegalArgumentException("Percentage rate exceeds supported precision");
                }
                yield new FeeRule.Percentage(rate, money(change.minimumFee().orElseThrow()), evidence);
            }
            case TIERED -> {
                requireShape(change, false, false, false, true);
                var ruleTiers = change.tiers().stream()
                        .map(tier -> new FeeRule.Tier(tier.upperBound(), money(tier.fee())))
                        .toList();
                yield new FeeRule.Tiered(ruleTiers, evidence);
            }
        };
    }

    private static void requireShape(RuleChange change, boolean fixed, boolean rate,
            boolean minimum, boolean tiered) {
        if (change.fixedFee().isPresent() != fixed || change.percentageRate().isPresent() != rate
                || change.minimumFee().isPresent() != minimum || !change.tiers().isEmpty() != tiered) {
            throw new IllegalArgumentException("Fee rule fields do not match the selected type");
        }
    }

    private static Money money(BigDecimal amount) {
        return new Money(amount, EGP);
    }

    private static void requireAdmin(ActorContext actor) {
        if (!(actor instanceof ActorContext.Authenticated authenticated)
                || authenticated.role() != AccountRole.ADMIN) {
            throw new SecurityException("Fee configuration requires an authenticated administrator");
        }
    }
}
