package com.paylink.paylink.catalog.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.BillerSummary;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceDetails;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.ContractValues;

/** Trusted Catalog configuration commands. Callers must supply a server-derived actor context. */
public interface CatalogAdminPort {
    BillerSummary createBiller(BillerChange change, ActorContext actor);

    BillerSummary updateBiller(UUID billerId, BillerChange change, ActorContext actor);

    BillerSummary setBillerActive(UUID billerId, boolean active, ActorContext actor);

    ServiceDetails createService(ServiceChange change, ActorContext actor);

    ServiceDetails updateService(UUID serviceId, ServiceChange change, ActorContext actor);

    ServiceDetails setServiceActive(UUID serviceId, boolean active, ActorContext actor);

    record BillerChange(String code, String displayName) {
        public BillerChange {
            ContractValues.token(code, 64);
            requireDisplayName(displayName);
        }
    }

    record ServiceChange(UUID billerId, String providerServiceCode, String displayName,
            Optional<BigDecimal> minimumAmount, Optional<BigDecimal> maximumAmount,
            List<SubscriberField> subscriberFields) {
        public ServiceChange {
            ContractValues.id(billerId);
            ContractValues.token(providerServiceCode, 64);
            requireDisplayName(displayName);
            Objects.requireNonNull(minimumAmount).ifPresent(CatalogAdminPort::positiveAmount);
            Objects.requireNonNull(maximumAmount).ifPresent(CatalogAdminPort::positiveAmount);
            if (minimumAmount.isPresent() && maximumAmount.isPresent()
                    && minimumAmount.orElseThrow().compareTo(maximumAmount.orElseThrow()) > 0) {
                throw new IllegalArgumentException("Minimum amount exceeds maximum amount");
            }
            subscriberFields = List.copyOf(subscriberFields);
            long uniqueNames = subscriberFields.stream().map(SubscriberField::name).distinct().count();
            if (subscriberFields.size() > 16 || uniqueNames != subscriberFields.size()) {
                throw new IllegalArgumentException("Invalid subscriber schema");
            }
        }
    }

    private static void positiveAmount(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.scale() > 2 || amount.precision() > 18) {
            throw new IllegalArgumentException("Invalid service amount constraint");
        }
    }

    private static void requireDisplayName(String value) {
        if (value == null || value.isBlank() || value.length() > 255) {
            throw new IllegalArgumentException("Invalid display name");
        }
    }
}
