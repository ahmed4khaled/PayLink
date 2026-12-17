package com.paylink.paylink.catalog.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.shared.ContractValues;

/** Customer-safe read contract for discovering enabled Catalog offerings. */
public interface CatalogDiscoveryPort {
    List<BillerSummary> listActiveBillers();

    List<ServiceSummary> listActiveServices(UUID billerId);

    ServiceDetails getService(ServiceId serviceId);

    record BillerSummary(UUID billerId, String code, String displayName) {
        public BillerSummary {
            ContractValues.id(billerId);
            ContractValues.token(code, 64);
            requireDisplayName(displayName);
        }
    }

    record ServiceSummary(UUID serviceId, UUID billerId, String displayName,
            Optional<BigDecimal> minimumAmount, Optional<BigDecimal> maximumAmount) {
        public ServiceSummary {
            ContractValues.id(serviceId);
            ContractValues.id(billerId);
            requireDisplayName(displayName);
            Objects.requireNonNull(minimumAmount).ifPresent(CatalogDiscoveryPort::positiveAmount);
            Objects.requireNonNull(maximumAmount).ifPresent(CatalogDiscoveryPort::positiveAmount);
            if (minimumAmount.isPresent() && maximumAmount.isPresent()
                    && minimumAmount.orElseThrow().compareTo(maximumAmount.orElseThrow()) > 0) {
                throw new IllegalArgumentException("Minimum amount exceeds maximum amount");
            }
        }
    }

    record ServiceDetails(UUID serviceId, UUID billerId, String billerCode, String billerName,
            String displayName, Optional<BigDecimal> minimumAmount, Optional<BigDecimal> maximumAmount,
            List<SubscriberField> subscriberFields) {
        public ServiceDetails {
            ContractValues.id(serviceId);
            ContractValues.id(billerId);
            ContractValues.token(billerCode, 64);
            requireDisplayName(billerName);
            requireDisplayName(displayName);
            Objects.requireNonNull(minimumAmount).ifPresent(CatalogDiscoveryPort::positiveAmount);
            Objects.requireNonNull(maximumAmount).ifPresent(CatalogDiscoveryPort::positiveAmount);
            subscriberFields = List.copyOf(subscriberFields);
            if (subscriberFields.size() > 16) {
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
