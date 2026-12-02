package com.paylink.foundationfixture;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface JpaProbeRepository extends JpaRepository<JpaProbe, Integer> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select probe from JpaProbe probe where probe.id = :id")
    Optional<JpaProbe> lockById(@Param("id") int id);
}
