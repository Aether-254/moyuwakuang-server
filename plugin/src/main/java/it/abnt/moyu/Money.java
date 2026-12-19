package it.abnt.moyu;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** All money is held as long cents (1 🐟 = 100). Never use floating point for balances. */
public final class Money {
    private Money() {}

    public static String format(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    /** Parses "1", "1.5", "0.01" into cents. Rejects more than two decimals. */
    public static long parse(String text) {
        if (text == null || !text.trim().matches("-?(0|[1-9][0-9]*)(\\.[0-9]{1,2})?"))
            throw new IllegalArgumentException("expected a decimal amount with at most two places");
        BigDecimal value = new BigDecimal(text.trim());
        return value.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    /** Applies a percentage and floors to whole cents, e.g. 15% of 0.06 = 0. */
    public static long percentFloor(long cents, int percent) {
        if (cents < 0 || percent < 0 || percent > 100) throw new IllegalArgumentException("invalid percentage or balance");
        return cents / 100 * percent + cents % 100 * percent / 100;
    }

    /** Applies a multiplier given in basis points (10000 = 1.0x), flooring, minimum 1 cent. */
    public static long scale(long cents, int basisPoints) {
        if (cents <= 0 || basisPoints <= 0) throw new IllegalArgumentException("price and multiplier must be positive");
        return Math.max(1, Math.floorDiv(Math.multiplyExact(cents, basisPoints), 10000));
    }
}
