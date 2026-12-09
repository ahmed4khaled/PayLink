package com.paylink.paylink.accounts.infrastructure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

@Entity
@Table(name = "account_credentials")
public class AccountCredentialEntity {
    @Id
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "password_hash", nullable = false, columnDefinition = "text")
    private String passwordHash;

    @Generated(event = EventType.INSERT)
    @Column(name = "changed_at", nullable = false, insertable = false, updatable = false)
    private Instant changedAt;

    protected AccountCredentialEntity() {
    }

    public AccountCredentialEntity(AccountId accountId, String passwordHash) {
        this.accountId = Objects.requireNonNull(accountId).value();
        this.passwordHash = Objects.requireNonNull(passwordHash);
    }

    public AccountId accountId() {
        return new AccountId(accountId);
    }

    public String passwordHash() {
        return passwordHash;
    }

    public Instant changedAt() {
        return changedAt;
    }
}
