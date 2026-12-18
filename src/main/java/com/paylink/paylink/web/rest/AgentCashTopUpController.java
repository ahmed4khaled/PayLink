package com.paylink.paylink.web.rest;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import com.paylink.paylink.accounts.application.AccountCashTopUpService;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpCommand;
import com.paylink.paylink.web.api.MoneyResponse;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Agent HTTP adapter for the existing D47 self-funded cash transfer application contract. */
@RestController
public class AgentCashTopUpController {
    private static final java.util.Currency EGP = java.util.Currency.getInstance("EGP");
    private final AccountCashTopUpService cashTopUps;

    public AgentCashTopUpController(AccountCashTopUpService cashTopUps) {
        this.cashTopUps = cashTopUps;
    }

    @PostMapping("/api/v1/agents/cash-top-ups")
    public ResponseEntity<CashTopUpResponse> transfer(@RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CashTopUpRequest request) {
        ContractValues.token(idempotencyKey, 128);
        var actor = AuthenticatedSessionContext.actor();
        var amount = new Money(new BigDecimal(request.amount()), EGP);
        var result = cashTopUps.transfer(new CashTopUpCommand(actor.accountId(),
                new AccountId(request.customerAccountId()), amount, idempotencyKey, actor));
        var response = new CashTopUpResponse(result.topUpId(), actor.accountId().value(),
                request.customerAccountId(), MoneyResponse.from(amount), result.replay());
        return ResponseEntity.status(result.replay() ? HttpStatus.OK : HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore()).body(response);
    }

    public static final class CashTopUpRequest {
        @JsonProperty("customerAccountId")
        @NotNull
        private UUID customerAccountId;

        @JsonProperty("amount")
        @NotBlank
        @Pattern(regexp = "^(?!0+(?:\\.0{1,2})?$)(0|[1-9][0-9]{0,15})(\\.[0-9]{1,2})?$")
        private String amount;

        public UUID customerAccountId() { return customerAccountId; }

        public String amount() { return amount; }

        @JsonAnySetter
        public void rejectUnknown(String name, JsonNode value) {
            throw new IllegalArgumentException("Unexpected cash top-up request property");
        }
    }

    public record CashTopUpResponse(UUID transferId, UUID sourceAccountId, UUID customerAccountId,
            MoneyResponse amount, boolean replay) { }
}
