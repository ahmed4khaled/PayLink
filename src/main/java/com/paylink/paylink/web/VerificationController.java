package com.paylink.paylink.web;

import java.util.UUID;

import com.paylink.paylink.accounts.application.AccountVerificationService;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(prefix = "paylink.accounts.verification", name = "admin-approval-enabled", havingValue = "true")
public class VerificationController {
    private final AccountVerificationService verification;

    public VerificationController(AccountVerificationService verification) {
        this.verification = verification;
    }

    @PostMapping("/api/v1/admin/accounts/{id}/verification")
    public Result verify(@PathVariable UUID id, @Valid @RequestBody Evidence evidence) {
        var result = verification.verify(id, evidence.evidenceReference(), AuthenticatedSessionContext.actor());
        return new Result(id, result.verificationLevel().name(), result.changed());
    }

    public record Evidence(@NotBlank String evidenceReference) { }
    public record Result(UUID accountId, String verificationLevel, boolean changed) { }
}
