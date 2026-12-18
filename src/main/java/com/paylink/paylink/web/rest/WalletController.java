package com.paylink.paylink.web.rest;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.MovementCursor;
import com.paylink.paylink.wallet.api.WalletPort.WalletMovement;
import com.paylink.paylink.web.api.MoneyResponse;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Owner-scoped read-only Wallet and Ledger endpoints. */
@RestController
public class WalletController {
    private final WalletPort wallet;

    public WalletController(WalletPort wallet) {
        this.wallet = wallet;
    }

    @GetMapping("/api/v1/wallet/balance")
    public ResponseEntity<BalanceResponse> balance() {
        var result = wallet.balanceForActor(AuthenticatedSessionContext.actor());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new BalanceResponse(MoneyResponse.from(result.available()), MoneyResponse.from(result.held())));
    }

    @GetMapping("/api/v1/wallet/movements")
    public ResponseEntity<MovementPageResponse> movements(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("History page size must be from 1 through 100");
        }
        Optional<MovementCursor> before = Optional.ofNullable(cursor).map(WalletController::decodeCursor);
        var page = wallet.movementHistory(AuthenticatedSessionContext.actor(), before, limit);
        var response = new MovementPageResponse(page.items().stream().map(MovementResponse::from).toList(),
                page.nextCursor().map(WalletController::encodeCursor).orElse(null));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
    }

    private static String encodeCursor(MovementCursor cursor) {
        String value = cursor.occurredAt() + "\n" + cursor.movementId();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static MovementCursor decodeCursor(String cursor) {
        try {
            String value = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = value.split("\\n", -1);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid history cursor");
            }
            Instant occurredAt = Instant.parse(parts[0]);
            UUID movementId = UUID.fromString(parts[1]);
            if (!movementId.toString().equalsIgnoreCase(parts[1])) {
                throw new IllegalArgumentException("Invalid history cursor");
            }
            return new MovementCursor(occurredAt, movementId);
        } catch (IllegalArgumentException | java.time.DateTimeException invalid) {
            throw new IllegalArgumentException("Invalid history cursor", invalid);
        }
    }

    public record BalanceResponse(MoneyResponse available, MoneyResponse held) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MovementPageResponse(List<MovementResponse> items, String nextCursor) {
        public MovementPageResponse {
            items = List.copyOf(items);
        }
    }

    public record MovementResponse(UUID movementId, String type, MoneyResponse availableChange,
            MoneyResponse heldChange, Instant occurredAt) {
        private static MovementResponse from(WalletMovement movement) {
            return new MovementResponse(movement.movementId(), movement.kind().name(),
                    MoneyResponse.from(movement.availableChange()), MoneyResponse.from(movement.heldChange()),
                    movement.occurredAt());
        }
    }
}
