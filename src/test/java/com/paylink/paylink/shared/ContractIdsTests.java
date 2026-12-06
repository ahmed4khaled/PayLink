package com.paylink.paylink.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.audit.api.AuditPort.AuditId;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.api.WalletPort.HoldId;
import com.paylink.paylink.wallet.api.WalletPort.MovementRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ContractIdsTests {

    @ParameterizedTest
    @MethodSource("idFactories")
    void rejectsNullAndNilIds(Function<UUID, ?> factory) {
        assertThrows(NullPointerException.class, () -> factory.apply(null));
        assertThrows(IllegalArgumentException.class, () -> factory.apply(new UUID(0, 0)));
    }

    @Test
    void equalityUsesTheValueAndTheIdentityType() {
        UUID id = new UUID(0, 1);
        assertEquals(new WalletId(id), new WalletId(new UUID(0, 1)));
        assertNotEquals(new WalletId(id), new WalletId(new UUID(0, 2)));
        assertNotEquals(new WalletId(id), new PaymentId(id));
        assertNotEquals(new HoldId(id), new MovementRef(id));
    }

    private static Stream<Function<UUID, ?>> idFactories() {
        return Stream.of(AccountId::new, AuditId::new, ServiceId::new, QuoteId::new, CorrelationId::new,
                PaymentId::new, WalletId::new, HoldId::new, MovementRef::new);
    }
}
