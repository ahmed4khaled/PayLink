package com.paylink.paylink.wallet.infrastructure;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface CommissionAwardRepository extends JpaRepository<CommissionAwardEntity, UUID> { }
