package com.paylink.paylink.fees.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort;
import com.paylink.paylink.fees.infrastructure.jpa.FeeConfigurationLock;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PromotionConfigurationService {
    private final JdbcTemplate jdbc;
    private final FeeConfigurationLock locks;
    private final CatalogDiscoveryPort catalog;
    private final AuditPort audit;
    private final Clock clock;

    PromotionConfigurationService(JdbcTemplate jdbc, FeeConfigurationLock locks, CatalogDiscoveryPort catalog,
            AuditPort audit, Clock clock) {
        this.jdbc = jdbc;
        this.locks = locks;
        this.catalog = catalog;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UUID configure(UUID biller, Optional<UUID> existing, LocalDate start, LocalDate end,
            boolean active, Authenticated actor) {
        if (actor.role() != AccountRole.ADMIN) {
            throw new SecurityException("Administrator required");
        }
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("Empty promotion period");
        }
        var id = existing.orElseGet(UUID::randomUUID);
        // Serialize even the first insertion. Check overlap in a fresh statement after acquiring the lock.
        locks.lockBiller(biller);
        if (active && catalog.listActiveBillers().stream().noneMatch(item -> item.billerId().equals(biller))) {
            throw new NoSuchElementException("Unknown active biller");
        }
        if (active && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM promotions WHERE biller_id = ? AND active
                    AND promotion_id <> ? AND starts_on < ? AND ends_on > ?)
                """, Boolean.class, biller, id, end, start))) {
            throw new IllegalStateException("Active promotion overlaps an existing period");
        }
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO promotions (promotion_id,biller_id,starts_on,ends_on,active) VALUES (?,?,?,?,?)",
                    id, biller, start, end, active);
        } else if (jdbc.update("UPDATE promotions SET starts_on=?, ends_on=?, active=? "
                + "WHERE promotion_id=? AND biller_id=?", start, end, active, id, biller) != 1) {
            throw new NoSuchElementException("Unknown promotion");
        }
        audit.append(new AuditFact(UUID.randomUUID(), actor, "fees.promotion.configured",
                active ? "admin.promotion.active" : "admin.promotion.disabled", clock.instant(),
                "fees", "promotion:" + id, Optional.empty()));
        return id;
    }
}
