
package com.library_management.loan.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class FineCalculatorTest {

    private static final Instant DUE =
            Instant.parse("2026-01-01T10:00:00Z");

    private final FineCalculator calculator =
            new FineCalculator(
                    new BigDecimal("5.00")
            );

    @Test
    void shouldNotChargeBeforeDueDate() {

        assertEquals(
                new BigDecimal("0.00"),
                calculator.calculate(
                        DUE,
                        DUE.minusSeconds(1)
                )
        );
    }

    @Test
    void shouldNotChargeAtDueDate() {

        assertEquals(
                new BigDecimal("0.00"),
                calculator.calculate(DUE, DUE)
        );
    }

    @Test
    void shouldChargeForPartialDay() {

        assertEquals(
                new BigDecimal("5.00"),
                calculator.calculate(
                        DUE,
                        DUE.plusSeconds(1)
                )
        );
    }

    @Test
    void shouldChargeForExactlyOneDay() {

        assertEquals(
                new BigDecimal("5.00"),
                calculator.calculate(
                        DUE,
                        DUE.plus(Duration.ofDays(1))
                )
        );
    }

    @Test
    void shouldRoundUpPartialSecondDay() {

        assertEquals(
                new BigDecimal("10.00"),
                calculator.calculate(
                        DUE,
                        DUE.plus(Duration.ofDays(1))
                                .plusSeconds(1)
                )
        );
    }

    @Test
    void shouldCalculateMultipleOverdueDays() {

        assertEquals(
                new BigDecimal("15.00"),
                calculator.calculate(
                        DUE,
                        DUE.plus(Duration.ofDays(3))
                )
        );
    }
}
