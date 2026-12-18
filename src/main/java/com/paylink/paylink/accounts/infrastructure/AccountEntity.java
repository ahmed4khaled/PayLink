package com.paylink.paylink.accounts.infrastructure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

@Entity
@Table(name = "accounts")
public class AccountEntity {
    @Id
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "normalized_phone", nullable = false, unique = true, length = 32)
    private String normalizedPhone;

    @Column(name = "full_name", nullable = false, columnDefinition = "text")
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 16)
    private AccountRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_level", nullable = false, length = 16)
    private VerificationLevel verificationLevel;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    protected AccountEntity() {
    }

    public AccountEntity(AccountId accountId, String normalizedPhone, String fullName,
            AccountRole role, VerificationLevel verificationLevel) {
        this.id = Objects.requireNonNull(accountId).value();
        this.normalizedPhone = Objects.requireNonNull(normalizedPhone);
        this.fullName = Objects.requireNonNull(fullName);
        this.role = Objects.requireNonNull(role);
        this.verificationLevel = Objects.requireNonNull(verificationLevel);
    }

    public AccountId accountId() {
        return new AccountId(id);
    }

    public String normalizedPhone() {
        return normalizedPhone;
    }

    public String fullName() {
        return fullName;
    }

    public AccountRole role() {
        return role;
    }

    public VerificationLevel verificationLevel() {
        return verificationLevel;
    }

    public void verify() {
        if (role != AccountRole.CUSTOMER || verificationLevel != VerificationLevel.BASIC) {
            throw new IllegalStateException("Only BASIC customers can be verified");
        }
        verificationLevel = VerificationLevel.VERIFIED;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
