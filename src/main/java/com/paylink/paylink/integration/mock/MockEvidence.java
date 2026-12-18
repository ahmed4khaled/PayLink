package com.paylink.paylink.integration.mock;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Currency;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** PROPOSED mock data checks. Public, reproducible identifiers cannot authenticate a provider. */
public final class MockEvidence {
    private MockEvidence() {}

    public static void require(boolean condition) {
        if (!condition) {
            throw new IllegalArgumentException("Invalid mock evidence");
        }
    }

    public static Money money(String amount, String currency) {
        require("EGP".equals(currency) && amount.matches("(?:0|[1-9][0-9]{0,15})(?:\\.[0-9]{1,2})?"));
        var money = new Money(new BigDecimal(amount), Currency.getInstance(currency));
        ContractValues.positiveEgp(money);
        return money;
    }

    public static ProviderEvidence check(String reference, String prefix, String correlation, String outcome,
            String service, Map<String, String> fields, String principal, String quote) {
        ContractValues.token(service, 64);
        var sorted = new TreeMap<>(ContractValues.subscriberFields(fields));
        StringBuilder content = new StringBuilder(String.join("\0", prefix, correlation, outcome, service,
                principal, quote));
        sorted.forEach((key, value) -> content.append('\0').append(key).append('\0').append(value));
        try {
            var digest = MessageDigest.getInstance("SHA-256")
                    .digest(content.toString().getBytes(StandardCharsets.UTF_8));
            require(reference.equals(prefix + HexFormat.of().formatHex(digest)));
            return new ProviderEvidence(reference);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
