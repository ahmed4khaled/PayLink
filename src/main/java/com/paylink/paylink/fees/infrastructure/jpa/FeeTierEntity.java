package com.paylink.paylink.fees.infrastructure.jpa;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "fee_tiers")
public class FeeTierEntity {
    @Id
    @Column(name = "fee_tier_id", nullable = false)
    private UUID id;

    @Column(name = "fee_rule_id", nullable = false)
    private UUID feeRuleId;

    @Column(name = "upper_bound", precision = 18, scale = 2)
    private BigDecimal upperBound;

    @Column(name = "fee", nullable = false, precision = 18, scale = 2)
    private BigDecimal fee;

    protected FeeTierEntity() {
    }

    public BigDecimal getUpperBound() {
        return upperBound;
    }

    public BigDecimal getFee() {
        return fee;
    }
}
