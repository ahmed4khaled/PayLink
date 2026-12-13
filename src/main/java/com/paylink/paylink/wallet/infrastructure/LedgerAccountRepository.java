package com.paylink.paylink.wallet.infrastructure;

import java.util.UUID;
import java.util.Optional;
import java.util.List;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccountEntity, UUID> {
    Optional<LedgerAccountEntity> findByWalletIdAndKind(UUID walletId, LedgerAccountEntity.Kind kind);

    Optional<LedgerAccountEntity> findBySystemCodeAndKind(String systemCode, LedgerAccountEntity.Kind kind);

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from LedgerAccountEntity account where account.systemCode = :code")
    Optional<LedgerAccountEntity> lockSystemAccount(@Param("code") String code);

    List<LedgerAccountEntity> findAllByWalletIdAndKindIn(UUID walletId, List<LedgerAccountEntity.Kind> kinds);
}
