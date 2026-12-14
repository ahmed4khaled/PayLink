package com.paylink.paylink.wallet.infrastructure;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "ledger_entries")
@IdClass(LedgerEntryId.class)
class LedgerEntryEntity {
    @Id
    @Column(name = "movement_id", nullable = false, updatable = false)
    private UUID movementId;

    @Id
    @Column(name = "line_no", nullable = false, updatable = false)
    private Integer lineNumber;

    @Column(name = "ledger_account_id", nullable = false, updatable = false)
    private UUID ledgerAccountId;

    @Column(name = "signed_amount", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal signedAmount;

    protected LedgerEntryEntity() { }

    LedgerEntryEntity(UUID movementId, int lineNumber, UUID ledgerAccountId, BigDecimal signedAmount) {
        this.movementId = movementId;
        this.lineNumber = lineNumber;
        this.ledgerAccountId = ledgerAccountId;
        this.signedAmount = signedAmount;
    }

    int lineNumber() { return lineNumber; }

    BigDecimal signedAmount() { return signedAmount; }
}
