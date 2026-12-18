package com.paylink.paylink.accounts.infrastructure;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<AccountEntity, UUID> {
    boolean existsByNormalizedPhone(String normalizedPhone);

    Optional<AccountEntity> findByNormalizedPhone(String normalizedPhone);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from AccountEntity account where account.id = :accountId")
    Optional<AccountEntity> lockById(@Param("accountId") UUID accountId);

    @Query("""
            select case when count(block) > 0 then true else false end
            from AccountBlockEntity block
            where block.accountId = :accountId
                and block.startsAt <= function('statement_timestamp')
                and (block.expiresAt is null or block.expiresAt > function('statement_timestamp'))
                and block.liftedAt is null
            """)
    boolean hasActiveBlock(@Param("accountId") UUID accountId);
}
