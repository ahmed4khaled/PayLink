package com.paylink.paylink.shared;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Currency;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Structural checks for the contract DTOs. Supplied amounts are validated without rounding. */
public final class ContractValues {
    private static final UUID NIL = new UUID(0, 0);
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final BigDecimal MAX_EGP = new BigDecimal("9999999999999999.99");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]*");

    private ContractValues() {
    }

    public static void id(UUID value) {
        Objects.requireNonNull(value, "id");
        if (NIL.equals(value)) {
            throw new IllegalArgumentException("ID must not be nil");
        }
    }

    public static void token(String value, int maxLength) {
        Objects.requireNonNull(value, "token");
        if (value.length() > maxLength || !TOKEN.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid token");
        }
    }

    public static Map<String, String> subscriberFields(Map<String, String> values) {
        var copy = Map.copyOf(values);
        if (copy.isEmpty() || copy.size() > 16) {
            throw new IllegalArgumentException("Invalid subscriber field count");
        }
        copy.forEach((name, value) -> {
            token(name, 64);
            if (value.length() > 128 || value.isBlank() || !value.equals(value.strip())
                    || value.codePoints().anyMatch(Character::isISOControl)
                    || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
                throw new IllegalArgumentException("Invalid subscriber value");
            }
        });
        return copy;
    }

    public static void egp(Money money) {
        Objects.requireNonNull(money, "money");
        var amount = money.amount();
        if (!EGP.equals(money.currency()) || amount.scale() > 2
                || amount.signum() < 0 || amount.compareTo(MAX_EGP) > 0) {
            throw new IllegalArgumentException("Expected non-negative EGP within NUMERIC(18,2)");
        }
    }

    public static void positiveEgp(Money money) {
        egp(money);
        if (money.amount().signum() == 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
    }

    public static void split(Money principal, Money fee) {
        positiveEgp(principal);
        egp(fee);
        egp(principal.add(fee));
    }

    public static void total(Money principal, Money fee, Money total) {
        split(principal, fee);
        egp(total);
        if (principal.add(fee).amount().compareTo(total.amount()) != 0) {
            throw new IllegalArgumentException("Total must equal principal plus fee");
        }
    }
}
