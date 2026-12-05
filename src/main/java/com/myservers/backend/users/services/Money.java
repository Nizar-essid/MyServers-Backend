package com.myservers.backend.users.services;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Amounts in dinars with millimes (3 decimals), exact. Every price, cost and balance is stored as
 * DECIMAL(14,3); numbers that still arrive as floating point (old clients, request parameters) are
 * converted from their decimal text, so 12.3f becomes 12.300 and not 12.30000019.
 */
public final class Money {

    public static final int SCALE = 3;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private Money() {
    }

    /** Like {@link #of(Number)}, but keeps {@code null} (an unknown price stays unknown). */
    public static BigDecimal ofNullable(Number value) {
        return value == null ? null : of(value);
    }

    /** A discount percentage (0 to 100), 3 decimals; {@code null} stays {@code null}. */
    public static BigDecimal percent(Number value) {
        return value == null ? null : of(value);
    }

    /**
     * {@code price} reduced by {@code percent} (0 to 100), rounded half up to 2 decimals as discounted
     * prices always were; no discount when the percentage is missing or not positive.
     */
    public static BigDecimal discounted(BigDecimal price, BigDecimal percent) {
        BigDecimal base = of(price);
        if (percent == null || percent.signum() <= 0) {
            return base;
        }
        BigDecimal kept = HUNDRED.subtract(percent.min(HUNDRED));
        return base.multiply(kept).divide(HUNDRED, 2, RoundingMode.HALF_UP).setScale(SCALE);
    }

    /** {@code a + b}, with missing values counted as zero. */
    public static BigDecimal add(BigDecimal a, BigDecimal b) {
        return of(a).add(of(b));
    }

    public static BigDecimal of(Number value) {
        if (value == null) {
            return ZERO;
        }
        BigDecimal amount;
        if (value instanceof BigDecimal decimal) {
            amount = decimal;
        } else if (value instanceof Float f) {
            check(f.doubleValue());
            amount = new BigDecimal(Float.toString(f));
        } else if (value instanceof Double d) {
            check(d);
            amount = BigDecimal.valueOf(d);
        } else {
            amount = BigDecimal.valueOf(value.longValue());
        }
        return amount.setScale(SCALE, RoundingMode.HALF_UP);
    }

    private static void check(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException("Invalid amount");
        }
    }
}
