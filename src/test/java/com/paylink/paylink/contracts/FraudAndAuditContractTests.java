package com.paylink.paylink.contracts;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;

class FraudAndAuditContractTests {
    private static final AccountId PAYER = new AccountId(new UUID(0, 1));
    private static final UUID FACT = new UUID(0, 2);
    private static final SystemActor SYSTEM = new SystemActor("payment-outcomes", new CorrelationId(new UUID(0, 3)));

    @Test
    void validatesLimitRangesAndBindsAttemptToLockedAccount() {
        var limits = new LimitSnapshot(egp("5"), egp("10000"), egp("5000"));
        var view = new AccountView(PAYER, AccountRole.CUSTOMER, VerificationLevel.BASIC, Optional.empty());
        var account = new AccountSnapshot(view, AdmissionBlockStatus.CLEAR);
        var ownAttempt = new AttemptSnapshot(new UUID(0, 4), PAYER, Instant.EPOCH);
        var otherAttempt = new AttemptSnapshot(new UUID(0, 5), new AccountId(new UUID(0, 6)), Instant.EPOCH);
        var date = LocalDate.of(2026, 12, 5);

        assertDoesNotThrow(() -> new FraudContext(account, ownAttempt, egp("350"), egp("2.50"),
                egp("0"), limits, date));
        assertThrows(IllegalArgumentException.class,
                () -> new LimitSnapshot(egp("10"), egp("5"), egp("100")));
        assertThrows(IllegalArgumentException.class,
                () -> new FraudContext(account, otherAttempt, egp("350"), egp("2.50"), egp("0"), limits, date));
    }

    @Test
    void auditFactRequiresTrustedActorAndSafeScalars() {
        var fact = audit("capture", "confirmed", Optional.of(new UUID(0, 7)));
        assertEquals(SYSTEM.correlationId(), fact.actor().correlationId());
        assertThrows(NullPointerException.class, () -> new AuditFact(FACT, null,
                "capture", "confirmed", Instant.EPOCH, "wallet", "payment-1", Optional.empty()));
        assertThrows(NullPointerException.class, () -> new AuditFact(FACT, SYSTEM,
                "capture", "confirmed", null, "wallet", "payment-1", Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> audit("capture", "", Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> audit("capture", "confirmed", Optional.of(new UUID(0, 0))));
    }

    private static AuditFact audit(String action, String reason, Optional<UUID> movement) {
        return new AuditFact(FACT, SYSTEM, action, reason, Instant.EPOCH, "wallet", "payment-1", movement);
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), Currency.getInstance("EGP"));
    }
}
