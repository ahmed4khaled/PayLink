package com.paylink.paylink.accounts.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountVerificationEventRepository extends JpaRepository<AccountVerificationEventEntity, UUID> {
    Optional<AccountVerificationEventEntity> findByAccountId(UUID accountId);
}
