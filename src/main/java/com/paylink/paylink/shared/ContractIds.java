package com.paylink.paylink.shared;

import java.util.UUID;

/** Cross-module scalar identities whose placement prevents reverse API dependencies. */
public final class ContractIds {
    private ContractIds() {
    }

    public record WalletId(UUID value) {
        public WalletId {
            ContractValues.id(value);
        }
    }

    public record PaymentId(UUID value) {
        public PaymentId {
            ContractValues.id(value);
        }
    }

    public record CorrelationId(UUID value) {
        public CorrelationId {
            ContractValues.id(value);
        }
    }
}
