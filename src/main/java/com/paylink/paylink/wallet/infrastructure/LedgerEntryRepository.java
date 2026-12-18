package com.paylink.paylink.wallet.infrastructure;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface LedgerEntryRepository extends JpaRepository<LedgerEntryEntity, LedgerEntryId> {
    List<LedgerEntryEntity> findAllByMovementId(UUID movementId);

    @Query("""
            select coalesce(sum(entry.signedAmount), 0)
            from LedgerEntryEntity entry, LedgerAccountEntity account
            where entry.ledgerAccountId = account.id and account.walletId = :walletId and account.kind = :kind
            """)
    BigDecimal balance(@Param("walletId") UUID walletId, @Param("kind") LedgerAccountEntity.Kind kind);
}
