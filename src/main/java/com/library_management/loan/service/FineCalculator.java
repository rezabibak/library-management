
package com.library_management.loan.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;

@Component
public class FineCalculator {

    private final BigDecimal dailyFine;

    public FineCalculator(
            @Value("${app.loan.daily-fine}")
            BigDecimal dailyFine) {

        if (dailyFine.signum() <= 0) {

            throw new IllegalArgumentException(
                    "Daily fine must be positive"
            );
        }

        this.dailyFine = dailyFine.setScale(
                2,
                RoundingMode.UNNECESSARY
        );
    }

    public BigDecimal calculate(
            Instant dueAt,
            Instant endAt) {

        if (!endAt.isAfter(dueAt)) {
            return BigDecimal.ZERO.setScale(2);
        }

        Duration overdue =
                Duration.between(dueAt, endAt);

        long fullDays = overdue.toDays();

        boolean hasPartialDay =
                overdue.compareTo(
                        Duration.ofDays(fullDays)
                ) > 0;

        long chargeableDays =
                fullDays + (hasPartialDay ? 1 : 0);

        return dailyFine.multiply(
                BigDecimal.valueOf(chargeableDays)
        );
    }
}
