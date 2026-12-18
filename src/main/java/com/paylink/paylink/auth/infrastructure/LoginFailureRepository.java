package com.paylink.paylink.auth.infrastructure;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LoginFailureRepository extends JpaRepository<LoginFailureEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select failure from LoginFailureEntity failure where failure.accountId = :accountId")
    Optional<LoginFailureEntity> lockByAccountId(@Param("accountId") UUID accountId);
}
