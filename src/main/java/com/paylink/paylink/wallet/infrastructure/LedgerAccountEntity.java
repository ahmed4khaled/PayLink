package com.paylink.paylink.wallet.infrastructure;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "ledger_accounts")
public class LedgerAccountEntity {
    @Id
    @Column(name = "ledger_account_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "wallet_id", updatable = false)
    private UUID walletId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16, updatable = false)
    private Kind kind;

    @Column(name = "system_code", updatable = false)
    private String systemCode;

    @Column(name = "currency", nullable = false, columnDefinition = "char(3)", insertable = false,
            updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private String currency;

    protected LedgerAccountEntity() {
    }

    public LedgerAccountEntity(UUID id, UUID walletId, Kind kind) {
        this(id, walletId, kind, null);
    }

    public LedgerAccountEntity(UUID id, UUID walletId, Kind kind, String systemCode) {
        this.id = id;
        this.walletId = walletId;
        this.kind = kind;
        this.systemCode = systemCode;
    }

    public UUID id() { return id; }

    public UUID walletId() { return walletId; }

    public Kind kind() { return kind; }

    public String systemCode() { return systemCode; }

    public enum Kind { AVAILABLE, HELD, CARD_CLEARING, BILLER_PAYABLE, FEE_INCOME }
}
