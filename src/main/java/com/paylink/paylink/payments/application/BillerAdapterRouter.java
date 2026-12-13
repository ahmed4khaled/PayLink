package com.paylink.paylink.payments.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.shared.ContractValues;
import org.springframework.stereotype.Component;

/** Routes catalog biller codes to registered BillerAdapter beans while rejecting duplicate codes. */
@Component
final class BillerAdapterRouter {
    private final Map<String, BillerAdapter> adaptersByCode;

    BillerAdapterRouter(List<BillerAdapter> adapters) {
        Objects.requireNonNull(adapters, "adapters");
        var indexed = new HashMap<String, BillerAdapter>();
        for (var adapter : adapters) {
            Objects.requireNonNull(adapter, "BillerAdapter bean must not be null");
            var code = adapter.code();
            ContractValues.token(code, 64);
            if (indexed.putIfAbsent(code, adapter) != null) {
                throw new IllegalStateException("Duplicate BillerAdapter registered for code: " + code);
            }
        }
        this.adaptersByCode = Map.copyOf(indexed);
    }

    Optional<BillerAdapter> find(String billerCode) {
        ContractValues.token(billerCode, 64);
        return Optional.ofNullable(adaptersByCode.get(billerCode));
    }
}
