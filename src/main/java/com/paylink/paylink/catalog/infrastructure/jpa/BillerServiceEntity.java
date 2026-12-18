package com.paylink.paylink.catalog.infrastructure.jpa;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "biller_services")
public class BillerServiceEntity {
    @Id
    @Column(name = "service_id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "biller_id", nullable = false)
    private BillerEntity biller;

    @Column(name = "provider_service_code", nullable = false, length = 64)
    private String providerServiceCode;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "minimum_amount", precision = 18, scale = 2)
    private BigDecimal minimumAmount;

    @Column(name = "maximum_amount", precision = 18, scale = 2)
    private BigDecimal maximumAmount;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected BillerServiceEntity() {
    }

    public static BillerServiceEntity create(UUID id, BillerEntity owningBiller, String serviceCode,
            String name, BigDecimal minimum, BigDecimal maximum) {
        var service = new BillerServiceEntity();
        service.id = id;
        service.biller = owningBiller;
        service.providerServiceCode = serviceCode;
        service.displayName = name;
        service.minimumAmount = minimum;
        service.maximumAmount = maximum;
        service.active = true;
        return service;
    }

    public void updateDefinition(String serviceCode, String name, BigDecimal minimum, BigDecimal maximum) {
        providerServiceCode = serviceCode;
        displayName = name;
        minimumAmount = minimum;
        maximumAmount = maximum;
    }

    public void setActive(boolean enabled) {
        active = enabled;
    }

    public UUID getId() {
        return id;
    }

    public BillerEntity getBiller() {
        return biller;
    }

    public String getProviderServiceCode() {
        return providerServiceCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isActive() {
        return active;
    }

    public BigDecimal getMinimumAmount() {
        return minimumAmount;
    }

    public BigDecimal getMaximumAmount() {
        return maximumAmount;
    }
}
