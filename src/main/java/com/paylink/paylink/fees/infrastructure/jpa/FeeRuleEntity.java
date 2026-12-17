package com.paylink.paylink.fees.infrastructure.jpa;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "fee_rules")
public class FeeRuleEntity {
    @Id
    @Column(name = "fee_rule_id", nullable = false)
    private UUID id;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Column(name = "kind", nullable = false, length = 12)
    private String kind;

    @Column(name = "fixed_fee", precision = 18, scale = 2)
    private BigDecimal fixedFee;

    @Column(name = "percentage_rate", precision = 12, scale = 8)
    private BigDecimal percentageRate;

    @Column(name = "minimum_fee", precision = 18, scale = 2)
    private BigDecimal minimumFee;

    @Column(name = "active", nullable = false)
    private boolean active;

    protected FeeRuleEntity() {
    }

    public static FeeRuleEntity create(UUID id, UUID service, String ruleKind, BigDecimal fixed,
            BigDecimal rate, BigDecimal minimum) {
        var rule = new FeeRuleEntity();
        rule.id = id;
        rule.serviceId = service;
        rule.kind = ruleKind;
        rule.fixedFee = fixed;
        rule.percentageRate = rate;
        rule.minimumFee = minimum;
        rule.active = true;
        return rule;
    }

    public void setActive(boolean enabled) {
        active = enabled;
    }

    public UUID getId() {
        return id;
    }

    public String getKind() {
        return kind;
    }

    public BigDecimal getFixedFee() {
        return fixedFee;
    }

    public BigDecimal getPercentageRate() {
        return percentageRate;
    }

    public BigDecimal getMinimumFee() {
        return minimumFee;
    }
}
