package com.supportos.tools.order;

import com.supportos.common.web.ApiException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Converts between rupees in the API and paise in the database. */
public final class Money {

    private Money() {
    }

    public static long toPaise(BigDecimal rupees) {
        if (rupees == null || rupees.signum() <= 0) {
            throw new ApiException(400, "INVALID_AMOUNT", "Amount must be greater than zero");
        }
        if (rupees.stripTrailingZeros().scale() > 2) {
            throw new ApiException(400, "INVALID_AMOUNT", "Amount can have at most 2 decimal places");
        }
        return rupees.movePointRight(2).longValueExact();
    }

    public static BigDecimal toRupees(long paise) {
        return BigDecimal.valueOf(paise).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY);
    }
}
