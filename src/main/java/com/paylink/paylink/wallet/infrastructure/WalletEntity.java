package com.paylink.paylink.wallet.infrastructure;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "wallets")
public class WalletEntity {
    @Id
    @Column(name = "wallet_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false, unique = true)
    private UUID accountId;

    @Column(name = "currency", nullable = false, columnDefinition = "char(3)", insertable = false,
            updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private String currency;

    protected WalletEntity() {
    }

    public WalletEntity(UUID id, UUID accountId) {
        this.id = id;
        this.accountId = accountId;
    }

    public UUID id() {
        return id;
    }

    public UUID accountId() {
        return accountId;
    }
}
