package it.abnt.moyu.fishshop;

import java.math.BigDecimal;

public final class FishMoney {
    private FishMoney() {}
    public static long parse(String value) {
        if (value == null || !value.matches("(0|[1-9][0-9]*)(\\.[0-9]{1,2})?"))
            throw new IllegalArgumentException("金额必须是非负十进制，最多两位小数");
        return new BigDecimal(value).movePointRight(2).longValueExact();
    }
    public static String format(long cents) { return BigDecimal.valueOf(cents, 2).toPlainString(); }
}
