package com.myservers.backend.users.services;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Amounts in dinars with millimes (3 decimals), exact. Prices are still stored as floating point
 * elsewhere; they are converted here, from their decimal text, so 12.3f becomes 12.300 and not
 * 12.30000019.
 */
public final class Money {

    public static final int SCALE = 3;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);

    private Money() {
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
