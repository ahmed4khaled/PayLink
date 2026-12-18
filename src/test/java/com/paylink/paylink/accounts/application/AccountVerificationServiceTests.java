package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.AccountVerificationEventEntity;
import com.paylink.paylink.accounts.infrastructure.AccountVerificationEventRepository;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AccountVerificationServiceTests {
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID CUSTOMER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-16T20:30:00.123456Z");
    private final AccountRepository accounts = org.mockito.Mockito.mock(AccountRepository.class);
    private final AccountVerificationEventRepository events =
            org.mockito.Mockito.mock(AccountVerificationEventRepository.class);
    private final AuditPort audit = org.mockito.Mockito.mock(AuditPort.class);
    private final AccountVerificationService service = new AccountVerificationService(accounts, events, audit,
            Clock.fixed(NOW, ZoneId.of("UTC")));
    private final AccountEntity admin = new AccountEntity(new AccountId(ADMIN_ID), "+201001234570", "Admin",
            AccountRole.ADMIN, VerificationLevel.BASIC);
    private final AccountEntity customer = new AccountEntity(new AccountId(CUSTOMER_ID), "+201001234571", "Customer",
            AccountRole.CUSTOMER, VerificationLevel.BASIC);

    @BeforeEach
    void accountsExist() {
        when(accounts.lockById(ADMIN_ID)).thenReturn(Optional.of(admin));
        when(accounts.lockById(CUSTOMER_ID)).thenReturn(Optional.of(customer));
    }

    @Test
    void verifiesBasicCustomerOnceWithEvidenceTrustedAdminAndAudit() {
        when(events.findByAccountId(CUSTOMER_ID)).thenReturn(Optional.empty());
        var actor = adminActor();

        var result = service.verify(CUSTOMER_ID, "kyc:case-2026-123", actor);
        var event = org.mockito.ArgumentCaptor.forClass(AccountVerificationEventEntity.class);
        var fact = org.mockito.ArgumentCaptor.forClass(AuditFact.class);
        verify(events).saveAndFlush(event.capture());
        verify(audit).append(fact.capture());

        assertEquals(VerificationLevel.VERIFIED, result.verificationLevel());
        assertTrue(result.changed());
        assertEquals("kyc:case-2026-123", result.evidence().evidenceReference());
        assertEquals(NOW, result.evidence().verifiedAt());
        assertEquals(ADMIN_ID, result.evidence().verifiedByAccountId());
        assertEquals(ADMIN_ID, event.getValue().verifiedByAccountId());
        assertEquals("ACCOUNT_VERIFIED", fact.getValue().action());
        assertEquals(ADMIN_ID, ((ActorContext.Authenticated) fact.getValue().actor()).accountId().value());
    }

    @Test
    void repeatedSameEvidenceIsIdempotentAndDifferentEvidenceConflicts() {
        var event = new AccountVerificationEventEntity(UUID.randomUUID(), CUSTOMER_ID, "kyc:case-2026-123", NOW,
                ADMIN_ID);
        when(events.findByAccountId(CUSTOMER_ID)).thenReturn(Optional.empty())
                .thenReturn(Optional.of(event));

        assertTrue(service.verify(CUSTOMER_ID, "kyc:case-2026-123", adminActor()).changed());
        var replay = service.verify(CUSTOMER_ID, "kyc:case-2026-123", adminActor());
        assertFalse(replay.changed());
        assertThrows(AccountVerificationService.VerificationConflictException.class,
                () -> service.verify(CUSTOMER_ID, "kyc:case-other", adminActor()));
        verify(events, times(1)).saveAndFlush(any());
        verify(audit, times(1)).append(any(AuditFact.class));
    }

    @Test
    void rejectsNonAdminSelfVerificationInvalidEvidenceAndNonCustomerTargets() {
        var customerActor = new ActorContext.Authenticated(new AccountId(CUSTOMER_ID), AccountRole.CUSTOMER,
                new CorrelationId(UUID.randomUUID()));
        assertThrows(SecurityException.class,
                () -> service.verify(CUSTOMER_ID, "kyc:case-2026-123", customerActor));
        assertThrows(IllegalArgumentException.class,
                () -> service.verify(CUSTOMER_ID, "contains spaces", adminActor()));
        assertThrows(SecurityException.class,
                () -> service.verify(ADMIN_ID, "kyc:case-2026-123", adminActor()));
        verify(events, never()).saveAndFlush(any());
        verify(audit, never()).append(any(AuditFact.class));
    }

    @Test
    void checksPersistedAdminRoleInsteadOfTrustingActorRole() {
        var forged = new ActorContext.Authenticated(new AccountId(CUSTOMER_ID), AccountRole.ADMIN,
                new CorrelationId(UUID.randomUUID()));
        assertThrows(SecurityException.class,
                () -> service.verify(CUSTOMER_ID, "kyc:case-2026-123", forged));
        verify(events, never()).saveAndFlush(any());
    }

    private static ActorContext.Authenticated adminActor() {
        return new ActorContext.Authenticated(new AccountId(ADMIN_ID), AccountRole.ADMIN,
                new CorrelationId(UUID.randomUUID()));
    }
}
