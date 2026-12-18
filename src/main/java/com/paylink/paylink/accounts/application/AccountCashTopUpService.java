package com.paylink.paylink.accounts.application;

import java.util.NoSuchElementException;
import java.util.Objects;

import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpCommand;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpResult;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Accounts authorization boundary for D47 Agent-to-Customer cash transfer postings. */
@Service
@Lazy
public class AccountCashTopUpService {
    private final AccountRepository accounts;
    private final WalletPort wallet;

    public AccountCashTopUpService(AccountRepository accounts, WalletPort wallet) {
        this.accounts = Objects.requireNonNull(accounts);
        this.wallet = Objects.requireNonNull(wallet);
    }

    @Transactional
    public CashTopUpResult transfer(CashTopUpCommand command) {
        Objects.requireNonNull(command);
        var agent = accounts.findById(command.agentAccountId().value())
                .orElseThrow(() -> new NoSuchElementException("Agent account not found"));
        var customer = accounts.findById(command.customerAccountId().value())
                .orElseThrow(() -> new NoSuchElementException("Customer account not found"));
        if (agent.role() != AccountRole.AGENT || !agent.accountId().equals(command.actor().accountId())) {
            throw new SecurityException("Persisted AGENT account must match the authenticated actor");
        }
        if (customer.role() != AccountRole.CUSTOMER) {
            throw new SecurityException("Cash top-up recipient must be a CUSTOMER account");
        }
        return wallet.cashTopUp(command);
    }
}
