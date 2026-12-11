package com.paylink.paylink.fees.infrastructure.jpa;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "promotions")
public class PromotionEntity {
    @Id
    @Column(name = "promotion_id", nullable = false)
    private UUID id;

    @Column(name = "biller_id", nullable = false)
    private UUID billerId;

    @Column(name = "starts_on", nullable = false)
    private LocalDate startsOn;

    @Column(name = "ends_on", nullable = false)
    private LocalDate endsOn;

    @Column(name = "active", nullable = false)
    private boolean active;

    protected PromotionEntity() {
    }

    public UUID getId() {
        return id;
    }
}
