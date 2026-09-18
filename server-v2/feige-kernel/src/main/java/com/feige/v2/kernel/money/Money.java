package com.feige.v2.kernel.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 不可变金额：最小货币单位（分）+ ISO-4217 币种。
 *
 * <p>V2 禁止用 double/float 表示金额；任何跨币种运算直接失败。
 */
public record Money(long minor, String currency) implements Comparable<Money> {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    public static final String CNY = "CNY";
    public static final Money ZERO_CNY = new Money(0L, CNY);

    public Money {
        Objects.requireNonNull(currency, "currency");
        if (!CURRENCY.matcher(currency).matches()) {
            throw new IllegalArgumentException("币种必须是 ISO-4217 三字母大写代码: " + currency);
        }
    }

    public static Money ofMinor(long minorUnits, String currency) {
        return new Money(minorUnits, currency);
    }

    public static Money ofCnyMinor(long minorUnits) {
        return new Money(minorUnits, CNY);
    }

    /** 元为单位的十进制输入，四舍五入到分；scale 超过 2 位才需要舍入。 */
    public static Money ofDecimal(BigDecimal yuan, String currency) {
        Objects.requireNonNull(yuan, "yuan");
        if (yuan.scale() > 18) {
            throw new IllegalArgumentException("金额精度过大: " + yuan);
        }
        BigDecimal scaled = yuan.movePointRight(2);
        if (scaled.precision() - scaled.scale() > 18) {
            throw new ArithmeticException("金额溢出 long 范围: " + yuan);
        }
        return new Money(scaled.setScale(0, RoundingMode.HALF_UP).longValueExact(), currency);
    }

    public static Money parseDecimal(String text, String currency) {
        return ofDecimal(new BigDecimal(text), currency);
    }

    public BigDecimal decimal() {
        return BigDecimal.valueOf(minor).movePointLeft(2);
    }

    public Money add(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(minor, other.minor), currency);
    }

    /** 结果为负即抛错；退款/扣减必须走 {@link #subtractOrNegative} 并由调用方显式表达意图。 */
    public Money subtract(Money other) {
        requireSameCurrency(other);
        long result = Math.subtractExact(minor, other.minor);
        if (result < 0) {
            throw new IllegalStateException("余额不足: " + this + " - " + other);
        }
        return new Money(result, currency);
    }

    public Money subtractOrNegative(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(minor, other.minor), currency);
    }

    public Money multiply(long factor) {
        return new Money(Math.multiplyExact(minor, factor), currency);
    }

    /** 按比例拆分并按分向下取整，余数归第一份，保证 sum(parts) == this。 */
    public Money[] split(int parts) {
        if (parts <= 0) {
            throw new IllegalArgumentException("拆分份数必须为正");
        }
        Money[] result = new Money[parts];
        long base = Math.floorDiv(minor, parts);
        long remainder = minor - base * parts;
        for (int i = 0; i < parts; i++) {
            result[i] = new Money(base + (i == 0 ? remainder : 0), currency);
        }
        return result;
    }

    public Money negate() {
        return new Money(Math.negateExact(minor), currency);
    }

    public boolean isNegative() {
        return minor < 0;
    }

    public boolean isPositive() {
        return minor > 0;
    }

    public boolean isZero() {
        return minor == 0;
    }

    public boolean isLessThan(Money other) {
        requireSameCurrency(other);
        return minor < other.minor;
    }

    public boolean isGreaterThan(Money other) {
        requireSameCurrency(other);
        return minor > other.minor;
    }

    public boolean isGreaterThanOrEqual(Money other) {
        requireSameCurrency(other);
        return minor >= other.minor;
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("币种不一致: " + currency + " vs " + other.currency);
        }
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return Long.compare(minor, other.minor);
    }

    @Override
    public String toString() {
        return currency + " " + decimal().toPlainString();
    }
}
