package com.paylink.paylink.web.rest;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.application.AccountBlockManagementService;
import com.paylink.paylink.accounts.application.AccountBlockManagementService.BlockView;
import com.paylink.paylink.accounts.application.AccountBlockManagementService.CreateManualBlock;
import com.paylink.paylink.accounts.application.AccountLookupService;
import com.paylink.paylink.accounts.application.AccountLookupService.AccountProfile;
import com.paylink.paylink.accounts.application.AccountRegistrationService;
import com.paylink.paylink.accounts.application.RegistrationCommand;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** HTTP adapters for customer registration, safe account lookup, and Support block management. */
@RestController
public class AccountsController {
    private final AccountRegistrationService registration;
    private final AccountLookupService lookup;
    private final AccountBlockManagementService blocks;
    private final Clock clock;

    public AccountsController(AccountRegistrationService registration, AccountLookupService lookup,
            AccountBlockManagementService blocks, Clock clock) {
        this.registration = registration;
        this.lookup = lookup;
        this.blocks = blocks;
        this.clock = clock;
    }

    @PostMapping("/api/v1/accounts")
    public ResponseEntity<AccountResponse> register(@Valid @RequestBody RegistrationRequest request) {
        AccountView account = registration.register(new RegistrationCommand(request.fullName(),
                request.phoneNumber(), request.password()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(AccountResponse.from(account));
    }

    @GetMapping("/api/v1/accounts/me")
    public ResponseEntity<AccountProfileResponse> currentAccount() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(AccountProfileResponse.from(lookup.current(AuthenticatedSessionContext.actor())));
    }

    @GetMapping("/api/v1/accounts/{accountId}")
    public ResponseEntity<AccountProfileResponse> account(@PathVariable UUID accountId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(AccountProfileResponse.from(lookup.lookup(accountId, AuthenticatedSessionContext.actor())));
    }

    @GetMapping("/api/v1/accounts/{accountId}/blocks")
    public ResponseEntity<List<BlockResponse>> blockHistory(@PathVariable UUID accountId) {
        var history = blocks.history(accountId, AuthenticatedSessionContext.actor()).stream()
                .map(BlockResponse::from).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history);
    }

    @PostMapping("/api/v1/accounts/{accountId}/blocks")
    public ResponseEntity<BlockResponse> block(@PathVariable UUID accountId,
            @Valid @RequestBody BlockRequest request) {
        var command = new CreateManualBlock(accountId, request.reasonCode(), clock.instant(),
                Optional.ofNullable(request.expiresAt()), Optional.ofNullable(request.sourceReference()));
        BlockView created = blocks.createManualBlock(command, AuthenticatedSessionContext.actor());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(BlockResponse.from(created));
    }

    @PostMapping("/api/v1/accounts/{accountId}/blocks/{blockId}/lift")
    public ResponseEntity<BlockResponse> lift(@PathVariable UUID accountId, @PathVariable UUID blockId,
            @Valid @RequestBody LiftBlockRequest request) {
        var lifted = blocks.liftManualBlock(accountId, blockId, request.reasonCode(),
                AuthenticatedSessionContext.actor());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(BlockResponse.from(lifted));
    }

    public static final class RegistrationRequest {
        @JsonProperty("fullName")
        @NotBlank
        @Size(max = 200)
        private String fullName;

        @JsonProperty("phoneNumber")
        @NotBlank
        @Size(max = 32)
        private String phoneNumber;

        @JsonProperty("password")
        @NotBlank
        @Size(max = 256)
        private String password;

        public String fullName() { return fullName; }

        public String phoneNumber() { return phoneNumber; }

        public String password() { return password; }

        @JsonAnySetter
        public void rejectUnknown(String name, JsonNode value) {
            throw new IllegalArgumentException("Unexpected registration request property");
        }

        @Override
        public String toString() {
            return "RegistrationRequest[fullName=redacted, phoneNumber=redacted, password=redacted]";
        }
    }

    public static final class BlockRequest {
        @JsonProperty("reasonCode")
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._:-]*$")
        @Size(max = 64)
        private String reasonCode;

        @JsonProperty("expiresAt")
        private Instant expiresAt;

        @JsonProperty("sourceReference")
        @Size(max = 128)
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._:-]*$")
        private String sourceReference;

        public String reasonCode() { return reasonCode; }

        public Instant expiresAt() { return expiresAt; }

        public String sourceReference() { return sourceReference; }

        @JsonAnySetter
        public void rejectUnknown(String name, JsonNode value) {
            throw new IllegalArgumentException("Unexpected block request property");
        }
    }

    public static final class LiftBlockRequest {
        @JsonProperty("reasonCode")
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._:-]*$")
        @Size(max = 64)
        private String reasonCode;

        public String reasonCode() { return reasonCode; }

        @JsonAnySetter
        public void rejectUnknown(String name, JsonNode value) {
            throw new IllegalArgumentException("Unexpected lift request property");
        }
    }

    public record AccountResponse(UUID accountId, AccountRole role, String verificationLevel) {
        private static AccountResponse from(AccountView view) {
            return new AccountResponse(view.accountId().value(), view.role(), view.verificationLevel().name());
        }
    }

    public record AccountProfileResponse(UUID accountId, String fullName, String phoneNumber,
            AccountRole role, String verificationLevel) {
        private static AccountProfileResponse from(AccountProfile profile) {
            return new AccountProfileResponse(profile.accountId().value(), profile.fullName(),
                    profile.phoneNumber(), profile.role(), profile.verificationLevel().name());
        }
    }

    public record BlockResponse(UUID blockId, UUID accountId, String kind, String reasonCode,
            Instant startsAt, Instant expiresAt, Instant createdAt, UUID createdByAccountId,
            Instant liftedAt, UUID liftedByAccountId, String liftReasonCode, String sourceReference) {
        private static BlockResponse from(BlockView view) {
            return new BlockResponse(view.blockId(), view.accountId(), view.kind().name(), view.reasonCode(),
                    view.startsAt(), view.expiresAt().orElse(null), view.createdAt(),
                    view.createdByAccountId().orElse(null), view.liftedAt().orElse(null),
                    view.liftedByAccountId().orElse(null), view.liftReasonCode().orElse(null),
                    view.sourceReference().orElse(null));
        }
    }
}
