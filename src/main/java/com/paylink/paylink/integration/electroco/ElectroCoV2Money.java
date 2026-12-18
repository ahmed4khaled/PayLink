package com.paylink.paylink.integration.electroco;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

import com.paylink.paylink.shared.Money;

/** Exact conversion for the provisional mock's integer piaster representation. */
final class ElectroCoV2Money {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final BigDecimal PIASTERS_PER_EGP = BigDecimal.valueOf(100);

    private ElectroCoV2Money() { }

    static long toPiasters(Money money) {
        if (money == null || !EGP.equals(money.currency())) {
            throw new IllegalArgumentException("ElectroCo V2 supports EGP only");
        }
        try {
            return money.amount().multiply(PIASTERS_PER_EGP)
                    .setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Amount is not representable as integer piasters", exception);
        }
    }

    static Money fromPiasters(long piasters) {
        if (piasters <= 0) {
            throw new IllegalArgumentException("Wire amount must be positive integer piasters");
        }
        return new Money(BigDecimal.valueOf(piasters).divide(PIASTERS_PER_EGP), EGP);
    }
}
