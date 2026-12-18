package com.paylink.paylink.payments.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.PayDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional persistence seam for AH-008. Callers own the transaction and must compose the
 * returned new admission with fraud, wallet and audit effects before commit.
 */
class PersistentPaymentAdmission {
    private final PaymentRepository payments;
    private final PaymentQuoteRepository quotes;
    private final PaymentStatusHistoryRepository history;
    private final AccountPort accounts;
    private final Clock clock;
    private final PaymentStateMachine states = new PaymentStateMachine();

    PersistentPaymentAdmission(PaymentRepository payments, PaymentQuoteRepository quotes,
            PaymentStatusHistoryRepository history, AccountPort accounts, Clock clock) {
        this.payments = payments;
        this.quotes = quotes;
        this.history = history;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Admission prepare(PayCommand command, ActorContext actor) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("Payment admission requires a caller-owned transaction");
        }
        var payer = authorize(actor);
        var existing = findExisting(payer, command);
        if (existing != null) {
            return existing;
        }

        AccountSnapshot account = accounts.lockForAdmission(payer.accountId());
        if (!account.account().accountId().equals(payer.accountId()) || account.account().role() != payer.role()) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        // Under PostgreSQL READ COMMITTED, this statement gets a fresh snapshot after a lock wait.
        // The caller's isolation level must preserve that visibility for payer/key rechecking.
        var afterLock = findExisting(payer, command);
        if (afterLock != null) {
            return afterLock;
        }
        if (account.blockStatus() == AdmissionBlockStatus.BLOCKED) {
            throw new PaymentFailure(Error.ACCOUNT_BLOCKED);
        }

        Instant admittedAt = clock.instant();
        var quote = quotes.findByIdAndPayerAccountId(command.quoteId().value(), payer.accountId().value())
                .orElseThrow(() -> new PaymentFailure(Error.NOT_FOUND));
        if (!admittedAt.isBefore(quote.expiresAt())) {
            throw new PaymentFailure(Error.QUOTE_EXPIRED);
        }
        var walletId = account.account().personalWalletId()
                .orElseThrow(() -> new PaymentFailure(Error.PAYER_WALLET_MISSING));

        var paymentId = UUID.randomUUID();
        var payment = new PaymentEntity(paymentId, "PAY-" + paymentId, payer.accountId().value(),
                walletId.value(), quote.id(), quote.billerId(), command.idempotencyKey(), admittedAt);
        payments.insert(payment);
        history.insert(new PaymentStatusHistoryEntity(paymentId, 1, null, PaymentStatus.INITIATED,
                "ADMITTED", null, admittedAt));
        ensureAdmissionIsCompletedBeforeCommit(paymentId);
        return new CreatedAdmission(PayDisposition.CREATED, payment, quote, account, admittedAt);
    }

    private Authenticated authorize(ActorContext actor) {
        if (!(actor instanceof Authenticated payer)
                || (payer.role() != AccountRole.CUSTOMER && payer.role() != AccountRole.AGENT)) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        return payer;
    }

    private Admission findExisting(Authenticated payer, PayCommand command) {
        var existing = payments.findByPayerAccountIdAndIdempotencyKey(payer.accountId().value(),
                command.idempotencyKey());
        if (existing.isEmpty()) {
            return null;
        }
        var payment = existing.get();
        if (!payment.quoteId().equals(command.quoteId().value())) {
            throw new PaymentFailure(Error.IDEMPOTENCY_CONFLICT);
        }
        var quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payer.accountId().value())
                .orElseThrow(() -> new IllegalStateException("Persisted payment has no payer-owned quote"));
        return new ReplayedAdmission(PayDisposition.REPLAYED, payment, quote);
    }

    private void ensureAdmissionIsCompletedBeforeCommit(UUID paymentId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                var payment = payments.findById(paymentId)
                        .orElseThrow(() -> new IllegalStateException("New payment disappeared before commit"));
                List<PaymentStatusHistoryEntity> entries = history.findByIdPaymentIdOrderByIdSequenceNoAsc(paymentId);
                validateAdmissionHistory(payment, entries);
            }
        });
    }

    private void validateAdmissionHistory(PaymentEntity payment, List<PaymentStatusHistoryEntity> entries) {
        if (payment.status() != PaymentStatus.FUNDS_HELD && payment.status() != PaymentStatus.REJECTED) {
            throw new IllegalStateException("Admission must finish in FUNDS_HELD or REJECTED");
        }
        if (entries.size() < 2) {
            throw new IllegalStateException("Admission must include its initial and terminal history entries");
        }

        PaymentStatus previous = null;
        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.get(index);
            int expectedSequence = index + 1;
            if (entry.id().sequenceNo() != expectedSequence) {
                throw new IllegalStateException("Admission history sequence numbers must be contiguous");
            }
            if (index == 0) {
                if (entry.fromStatus() != null || entry.toStatus() != PaymentStatus.INITIATED) {
                    throw new IllegalStateException("Admission history must start at INITIATED sequence 1");
                }
            } else if (entry.fromStatus() != previous || !states.canTransition(entry.fromStatus(), entry.toStatus())) {
                throw new IllegalStateException("Admission history contains a discontinuous or invalid transition");
            }
            previous = entry.toStatus();
        }

        if (previous != payment.status()) {
            throw new IllegalStateException("Admission history must end in the persisted payment status");
        }
    }

    sealed interface Admission permits CreatedAdmission, ReplayedAdmission {
        PayDisposition disposition();

        PaymentEntity payment();

        PaymentQuoteEntity quote();
    }

    record CreatedAdmission(PayDisposition disposition, PaymentEntity payment, PaymentQuoteEntity quote,
            AccountSnapshot accountSnapshot, Instant admittedAt) implements Admission {
    }

    record ReplayedAdmission(PayDisposition disposition, PaymentEntity payment,
            PaymentQuoteEntity quote) implements Admission {
    }
}
