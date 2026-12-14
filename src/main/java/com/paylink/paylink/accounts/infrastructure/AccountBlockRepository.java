package com.paylink.paylink.accounts.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountBlockRepository extends JpaRepository<AccountBlockEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select block from AccountBlockEntity block where block.id = :blockId and block.accountId = :accountId")
    Optional<AccountBlockEntity> lockByIdAndAccountId(@Param("blockId") UUID blockId,
            @Param("accountId") UUID accountId);

    List<AccountBlockEntity> findByAccountIdOrderByCreatedAtDescIdDesc(UUID accountId);
}
