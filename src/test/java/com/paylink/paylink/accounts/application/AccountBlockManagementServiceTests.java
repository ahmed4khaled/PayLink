package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.infrastructure.AccountBlockEntity;
import com.paylink.paylink.accounts.infrastructure.AccountBlockRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort.VelocityBlockCommand;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AccountBlockManagementServiceTests {
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final AccountBlockRepository blocks = mock(AccountBlockRepository.class);
    private final AuditPort audit = mock(AuditPort.class);
    private final Instant now = Instant.parse("2026-12-12T10:00:00.123456789Z");
    private final AccountBlockManagementService service = new AccountBlockManagementService(accounts, blocks, audit,
            Clock.fixed(now, ZoneOffset.UTC));
    private final UUID targetId = UUID.randomUUID();
    private final UUID supportId = UUID.randomUUID();
    private final ActorContext.Authenticated support = new ActorContext.Authenticated(new AccountId(supportId),
            AccountRole.SUPPORT, new CorrelationId(UUID.randomUUID()));

    @BeforeEach
    void supportAccountExists() {
        var entity = new AccountEntity(new AccountId(supportId), "+201000000001", "Support", AccountRole.SUPPORT,
                VerificationLevel.VERIFIED);
        when(accounts.findById(supportId)).thenReturn(Optional.of(entity));
        when(accounts.lockById(targetId)).thenReturn(Optional.of(entity));
    }

    @Test
    void createsIndefiniteManualBlockAndAppendsAudit() {
        var command = new AccountBlockManagementService.CreateManualBlock(targetId, "POLICY_REVIEW", now,
                Optional.empty(), Optional.of("case-123"));
        when(blocks.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.createManualBlock(command, support);

        assertEquals(AccountBlockEntity.Kind.MANUAL, result.kind());
        assertEquals(Optional.empty(), result.expiresAt());
        assertEquals(now.truncatedTo(java.time.temporal.ChronoUnit.MICROS), result.startsAt());
        verify(audit).append(any(AuditPort.AuditFact.class));
        verify(accounts).lockById(targetId);
    }

    @Test
    void rejectsExpiryAtOrBeforeStart() {
        assertThrows(IllegalArgumentException.class, () -> new AccountBlockManagementService.CreateManualBlock(
                targetId, "POLICY_REVIEW", now, Optional.of(now), Optional.empty()));
        var starts = Instant.parse("2026-12-12T10:00:00.123456100Z");
        var ends = Instant.parse("2026-12-12T10:00:00.123456900Z");
        assertThrows(IllegalArgumentException.class, () -> new AccountBlockManagementService.CreateManualBlock(
                targetId, "POLICY_REVIEW", starts, Optional.of(ends), Optional.empty()));
    }

    @Test
    void acceptsTimeBoundBlockWhenExpiryIsAfterStart() {
        var expiry = now.plusSeconds(60);
        var command = new AccountBlockManagementService.CreateManualBlock(targetId, "POLICY_REVIEW", now,
                Optional.of(expiry), Optional.empty());

        assertEquals(Optional.of(expiry), command.expiresAt());
    }

    @Test
    void refusesCallerRoleThatDoesNotMatchPersistedSupportRole() {
        var forged = new ActorContext.Authenticated(new AccountId(supportId), AccountRole.SUPPORT,
                support.correlationId());
        var regular = new AccountEntity(new AccountId(supportId), "+201000000001", "Customer", AccountRole.CUSTOMER,
                VerificationLevel.BASIC);
        when(accounts.findById(supportId)).thenReturn(Optional.of(regular));
        var command = new AccountBlockManagementService.CreateManualBlock(targetId, "POLICY_REVIEW", now,
                Optional.empty(), Optional.empty());

        assertThrows(SecurityException.class, () -> service.createManualBlock(command, forged));
        verify(blocks, never()).saveAndFlush(any());
        verify(audit, never()).append(any(AuditPort.AuditFact.class));
    }

    @Test
    void liftsOnlyTheSelectedManualBlockAndAuditsTheChange() {
        var blockId = UUID.randomUUID();
        var block = new AccountBlockEntity(blockId, targetId, AccountBlockEntity.Kind.MANUAL, "POLICY_REVIEW",
                now.minusSeconds(30), null, supportId, null);
        when(accounts.lockById(targetId)).thenReturn(Optional.of(new AccountEntity(new AccountId(targetId),
                "+201000000002", "Target", AccountRole.CUSTOMER, VerificationLevel.BASIC)));
        when(blocks.lockByIdAndAccountId(blockId, targetId)).thenReturn(Optional.of(block));
        when(blocks.saveAndFlush(block)).thenReturn(block);

        var result = service.liftManualBlock(targetId, blockId, "REVIEW_CLEARED", support);

        assertEquals(Optional.of(now.truncatedTo(java.time.temporal.ChronoUnit.MICROS)), result.liftedAt());
        assertEquals(Optional.of(supportId), result.liftedByAccountId());
        assertEquals(Optional.of("REVIEW_CLEARED"), result.liftReasonCode());
        verify(blocks).lockByIdAndAccountId(blockId, targetId);
        verify(audit).append(any(AuditPort.AuditFact.class));
    }

    @Test
    void refusesVelocityBlockLifting() {
        var blockId = UUID.randomUUID();
        var block = new AccountBlockEntity(blockId, targetId, AccountBlockEntity.Kind.VELOCITY, "VELOCITY_LIMIT",
                now.minusSeconds(30), null, supportId, null);
        when(blocks.lockByIdAndAccountId(blockId, targetId)).thenReturn(Optional.of(block));

        assertThrows(IllegalArgumentException.class,
                () -> service.liftManualBlock(targetId, blockId, "REVIEW_CLEARED", support));
        verify(audit, never()).append(any(AuditPort.AuditFact.class));
    }

    @Test
    void rejectsMissingSelectedBlockAndDoesNotAppendAudit() {
        var blockId = UUID.randomUUID();
        when(blocks.lockByIdAndAccountId(blockId, targetId)).thenReturn(Optional.empty());

        assertThrows(java.util.NoSuchElementException.class,
                () -> service.liftManualBlock(targetId, blockId, "REVIEW_CLEARED", support));
        verify(audit, never()).append(any(AuditPort.AuditFact.class));
    }

    @Test
    void rejectsRepeatedLift() {
        var blockId = UUID.randomUUID();
        var block = new AccountBlockEntity(blockId, targetId, AccountBlockEntity.Kind.MANUAL, "POLICY_REVIEW",
                now.minusSeconds(30), null, supportId, null);
        block.lift(now.minusSeconds(1), supportId, "ALREADY_CLEARED");
        when(blocks.lockByIdAndAccountId(blockId, targetId)).thenReturn(Optional.of(block));

        assertThrows(IllegalStateException.class,
                () -> service.liftManualBlock(targetId, blockId, "REVIEW_CLEARED", support));
        verify(audit, never()).append(any(AuditPort.AuditFact.class));
    }

    @Test
    void rejectsLiftingBeforeTheEffectiveStart() {
        var blockId = UUID.randomUUID();
        var block = new AccountBlockEntity(blockId, targetId, AccountBlockEntity.Kind.MANUAL, "POLICY_REVIEW",
                now.plusSeconds(30), null, supportId, null);
        when(blocks.lockByIdAndAccountId(blockId, targetId)).thenReturn(Optional.of(block));

        assertThrows(IllegalStateException.class,
                () -> service.liftManualBlock(targetId, blockId, "REVIEW_CLEARED", support));
        verify(audit, never()).append(any(AuditPort.AuditFact.class));
    }

    @Test
    void createsAnAccountsOwnedVelocityBlockWithTheFraudExpiryAndAudit() {
        var payer = new ActorContext.Authenticated(new AccountId(targetId), AccountRole.CUSTOMER,
                new CorrelationId(UUID.randomUUID()));
        var account = new AccountEntity(new AccountId(targetId), "+201000000002", "Target", AccountRole.CUSTOMER,
                VerificationLevel.BASIC);
        when(accounts.lockById(targetId)).thenReturn(Optional.of(account));
        when(blocks.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var command = new VelocityBlockCommand(new AccountId(targetId), new PaymentId(UUID.randomUUID()), now,
                now.plusSeconds(600), payer);

        assertEquals(true, service.createVelocityBlock(command));

        var block = org.mockito.ArgumentCaptor.forClass(AccountBlockEntity.class);
        verify(blocks).saveAndFlush(block.capture());
        assertEquals(AccountBlockEntity.Kind.VELOCITY, block.getValue().kind());
        assertEquals("VELOCITY_LIMIT_EXCEEDED", block.getValue().reasonCode());
        assertEquals(now.truncatedTo(java.time.temporal.ChronoUnit.MICROS), block.getValue().startsAt());
        assertEquals(now.plusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                block.getValue().expiresAt());
        verify(audit).append(org.mockito.ArgumentMatchers.argThat(fact ->
                fact.action().equals("ACCOUNT_VELOCITY_BLOCK_CREATED")));
    }

    @Test
    void doesNotRenewAnExistingActiveBlock() {
        var payer = new ActorContext.Authenticated(new AccountId(targetId), AccountRole.CUSTOMER,
                new CorrelationId(UUID.randomUUID()));
        var account = new AccountEntity(new AccountId(targetId), "+201000000002", "Target", AccountRole.CUSTOMER,
                VerificationLevel.BASIC);
        when(accounts.lockById(targetId)).thenReturn(Optional.of(account));
        when(accounts.hasActiveBlock(targetId)).thenReturn(true);
        var command = new VelocityBlockCommand(new AccountId(targetId), new PaymentId(UUID.randomUUID()), now,
                now.plusSeconds(600), payer);

        assertEquals(false, service.createVelocityBlock(command));

        verify(blocks, never()).saveAndFlush(any());
        verify(audit, never()).append(any(AuditPort.AuditFact.class));
    }
}
