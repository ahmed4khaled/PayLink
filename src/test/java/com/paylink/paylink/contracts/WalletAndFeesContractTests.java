package com.paylink.paylink.contracts;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fees.api.FeePort.CommissionPlan;
import com.paylink.paylink.fees.api.FeePort.FeeQuote;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort.CaptureCommand;
import com.paylink.paylink.wallet.api.WalletPort.CommissionPosting;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.HoldId;
import com.paylink.paylink.wallet.api.WalletPort.MovementRef;
import com.paylink.paylink.wallet.api.WalletPort.OperationKey;
import com.paylink.paylink.wallet.api.WalletPort.ReleaseCommand;
import org.junit.jupiter.api.Test;

class WalletAndFeesContractTests {
    private static final AccountId PAYER = new AccountId(new UUID(0, 1));
    private static final WalletId WALLET = new WalletId(new UUID(0, 2));
    private static final PaymentId PAYMENT = new PaymentId(new UUID(0, 3));
    private static final OperationKey KEY = new OperationKey("payment-3:HOLD");
    private static final CorrelationId TRACE = new CorrelationId(new UUID(0, 4));
    private static final Authenticated ACTOR = new Authenticated(PAYER, AccountRole.CUSTOMER, TRACE);

    @Test
    void walletOwnedCommandsUseScalarUuidAccountIdentifiers() {
        assertEquals(UUID.class, HoldCommand.class.getRecordComponents()[0].getType());
        assertEquals(UUID.class, CommissionPosting.class.getRecordComponents()[1].getType());
    }

    @Test
    void postingDtosCarryTheTrustedActorAndCorrelation() {
        var hold = new HoldCommand(PAYER.value(), WALLET, PAYMENT, "ElectroCo", egp("350"), egp("2.50"), KEY,
                ACTOR);
        var system = new SystemActor("payment-outcomes", TRACE);
        var holdId = new HoldId(new UUID(0, 5));
        var capture = new CaptureCommand(PAYMENT, holdId, new OperationKey("payment-3:CAPTURE"), system);
        var release = new ReleaseCommand(PAYMENT, holdId, new OperationKey("payment-3:RELEASE"), system);

        assertEquals(TRACE, hold.actor().correlationId());
        assertEquals(system, capture.actor());
        assertEquals(system, release.actor());
        assertThrows(NullPointerException.class,
                () -> new HoldCommand(PAYER.value(), WALLET, PAYMENT, "ElectroCo", egp("350"), egp("2.50"), KEY,
                        null));
        assertThrows(IllegalArgumentException.class, () -> new HoldCommand(new UUID(0, 7),
                WALLET, PAYMENT, "ElectroCo", egp("350"), egp("2.50"), KEY, ACTOR));
        assertThrows(IllegalArgumentException.class,
                () -> new HoldCommand(new UUID(0, 0), WALLET, PAYMENT, "ElectroCo", egp("350"), egp("2.50"),
                        KEY, ACTOR));
    }

    @Test
    void holdIdentityMustMatchTheOriginalMovement() {
        var hold = new HoldId(new UUID(0, 5));
        assertDoesNotThrow(() -> new Held(hold, new MovementRef(new UUID(0, 5))));
        assertThrows(IllegalArgumentException.class, () -> new Held(hold, new MovementRef(new UUID(0, 6))));
    }

    @Test
    void acceptsZeroCalculatedCommissionButRequiresPositivePosting() {
        var key = new OperationKey("payment-3:COMMISSION");
        var actor = new SystemActor("payment-outcomes", TRACE);
        assertDoesNotThrow(() -> new CommissionPlan(egp("0"), "fee-rule-a"));
        assertDoesNotThrow(() -> new CommissionPosting(PAYMENT, PAYER.value(), WALLET, egp("1"), key, actor));
        assertThrows(IllegalArgumentException.class,
                () -> new CommissionPosting(PAYMENT, PAYER.value(), WALLET, egp("0"), key, actor));
        assertThrows(NullPointerException.class,
                () -> new CommissionPosting(PAYMENT, null, WALLET, egp("1"), key, actor));
        assertThrows(IllegalArgumentException.class,
                () -> new CommissionPosting(PAYMENT, new UUID(0, 0), WALLET, egp("1"), key, actor));
    }

    @Test
    void acceptsExactFeeQuoteButRejectsInconsistentTotal() {
        var serviceId = new ServiceId(new UUID(0, 7));
        var date = LocalDate.of(2026, 12, 5);
        var quote = new FeeQuote(serviceId, date, egp("350"), egp("2.50"), egp("352.50"), "fee-rule-a");
        assertEquals(egp("352.50"), quote.total());
        assertThrows(IllegalArgumentException.class,
                () -> new FeeQuote(serviceId, date, egp("350"), egp("2.50"), egp("352.51"), "fee-rule-a"));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), Currency.getInstance("EGP"));
    }
}
