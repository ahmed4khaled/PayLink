package com.paylink.paylink.payments.domain;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;

/** Read-only owner-scoped lookup of an already admitted payment. */
@Service
public class PaymentLookupService {
    private static final Set<String> CUSTOMER_SAFE_CODES = Set.of(
            "INSUFFICIENT_FUNDS", "DAILY_LIMIT_EXCEEDED", "PAYMENT_BELOW_MINIMUM",
            "PAYMENT_ABOVE_MAXIMUM", "VELOCITY_LIMIT_EXCEEDED", "BILLER_DECLINED", "BILLER_TIMEOUT",
            "BILL_AMOUNT_EXCEEDED");

    private final PaymentRepository payments;
    private final PaymentQuoteRepository quotes;
    private final AccountPort accounts;

    public PaymentLookupService(PaymentRepository payments, PaymentQuoteRepository quotes, AccountPort accounts) {
        this.payments = payments;
        this.quotes = quotes;
        this.accounts = accounts;
    }

    @Transactional(readOnly = true)
    public PaymentView get(PaymentReference reference, ActorContext actor) {
        Authenticated caller = authorize(actor);
        PaymentEntity payment = payments.findByPublicReference(reference.value())
                .filter(candidate -> candidate.payerAccountId().equals(caller.accountId().value()))
                .orElseThrow(() -> new PaymentFailure(Error.NOT_FOUND));
        PaymentQuoteEntity quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payment.payerAccountId())
                .orElseThrow(() -> new PaymentFailure(Error.NOT_FOUND));
        Optional<String> result = Optional.ofNullable(payment.resultCode()).filter(CUSTOMER_SAFE_CODES::contains);
        Optional<String> receipt = payment.status() == PaymentStatus.COMPLETED
                ? Optional.ofNullable(payment.receiptReference()) : Optional.empty();
        return new PaymentView(reference, PaymentState.valueOf(payment.status().name()), quote.principal(),
                quote.fee(), quote.total(), result, receipt);
    }

    private Authenticated authorize(ActorContext actor) {
        if (!(actor instanceof Authenticated caller)
                || (caller.role() != AccountRole.CUSTOMER && caller.role() != AccountRole.AGENT)) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        try {
            var authoritative = accounts.get(caller.accountId());
            if (!authoritative.accountId().equals(caller.accountId()) || authoritative.role() != caller.role()) {
                throw new PaymentFailure(Error.FORBIDDEN);
            }
        } catch (NoSuchElementException missingAccount) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        return caller;
    }
}
