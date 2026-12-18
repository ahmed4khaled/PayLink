package com.paylink.paylink.fraud.application;

import java.time.Clock;
import java.util.Currency;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.fraud.api.LimitConfigurationPort;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.LimitConfiguration;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.Update;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.Money;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads a coherent runtime snapshot and changes all limit values with one audited version. */
@Service
public class LimitConfigurationService implements LimitConfigurationPort {
    private static final Currency EGP = Currency.getInstance("EGP");

    private final JdbcTemplate jdbc;
    private final AuditPort audit;
    private final Clock clock;

    public LimitConfigurationService(JdbcTemplate jdbc, AuditPort audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public LimitSnapshot limitsFor(VerificationLevel level) {
        return select(" FOR SHARE").forLevel(level);
    }

    @Override
    @Transactional(readOnly = true)
    public LimitConfiguration current() {
        return select("");
    }

    @Override
    @Transactional
    public LimitConfiguration update(Update change, ActorContext actor) {
        requireAdmin(actor);
        var existing = select(" FOR UPDATE");
        if (existing.version() != change.expectedVersion()) {
            throw new LimitConfigurationConflictException();
        }
        var nextVersion = Math.addExact(existing.version(), 1);
        var updated = jdbc.update("""
                UPDATE payment_limit_configuration
                SET version = ?, basic_daily_limit = ?, verified_daily_limit = ?,
                    single_minimum = ?, single_maximum = ?, updated_at = ?
                WHERE configuration_id = 1 AND version = ?
                """, nextVersion, change.basicDailyLimit().amount(), change.verifiedDailyLimit().amount(),
                change.singleMinimum().amount(), change.singleMaximum().amount(),
                java.sql.Timestamp.from(clock.instant()), existing.version());
        if (updated != 1) {
            throw new LimitConfigurationConflictException();
        }
        audit.append(new AuditFact(UUID.randomUUID(), actor, "payment.limits.updated",
                "admin.payment.limits", clock.instant(), "payment-limits", "version:" + nextVersion,
                Optional.empty()));
        return new LimitConfiguration(nextVersion, change.basicDailyLimit(), change.verifiedDailyLimit(),
                change.singleMinimum(), change.singleMaximum());
    }

    private LimitConfiguration select(String lockClause) {
        return jdbc.query("""
                SELECT version, basic_daily_limit, verified_daily_limit, single_minimum, single_maximum
                FROM payment_limit_configuration WHERE configuration_id = 1
                """ + lockClause, result -> {
            if (!result.next()) {
                throw new NoSuchElementException("Payment limit configuration is not initialized");
            }
            return new LimitConfiguration(result.getLong("version"),
                    money(result.getBigDecimal("basic_daily_limit")),
                    money(result.getBigDecimal("verified_daily_limit")),
                    money(result.getBigDecimal("single_minimum")), money(result.getBigDecimal("single_maximum")));
        });
    }

    private static Money money(java.math.BigDecimal amount) {
        return new Money(amount, EGP);
    }

    private static void requireAdmin(ActorContext actor) {
        if (!(actor instanceof ActorContext.Authenticated authenticated)
                || authenticated.role() != AccountRole.ADMIN) {
            throw new SecurityException("Payment limit configuration requires an authenticated administrator");
        }
    }
}
