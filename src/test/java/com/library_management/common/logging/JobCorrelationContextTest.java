
package com.library_management.common.logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.slf4j.MDC;

import static org.junit.jupiter.api.Assertions.*;

class JobCorrelationContextTest {

    @AfterEach
    void cleanUp() {

        MDC.clear();
    }

    @Test
    void shouldAssignCorrelationIdToJobExecution() {

        JobCorrelationContext.run(
                "overdue-fine-job",
                () -> {

                    String correlationId =
                            MDC.get(
                                    CorrelationId.MDC_KEY
                            );

                    assertNotNull(correlationId);

                    assertTrue(
                            correlationId.startsWith(
                                    "overdue-fine-job-"
                            )
                    );
                }
        );

        assertNull(
                MDC.get(CorrelationId.MDC_KEY)
        );
    }

    @Test
    void shouldClearContextWhenJobFails() {

        assertThrows(
                IllegalStateException.class,
                () -> JobCorrelationContext.run(
                        "reservation-expiration-job",
                        () -> {

                            throw new IllegalStateException(
                                    "Simulated job failure"
                            );
                        }
                )
        );

        // A failed execution must not contaminate
        // the scheduler thread's next execution.
        assertNull(
                MDC.get(CorrelationId.MDC_KEY)
        );
    }

    @Test
    void shouldRestoreExistingContext() {

        MDC.put(
                CorrelationId.MDC_KEY,
                "outer-context"
        );

        JobCorrelationContext.run(
                "test-job",
                () -> assertTrue(
                        MDC.get(
                                CorrelationId.MDC_KEY
                        ).startsWith("test-job-")
                )
        );

        assertEquals(
                "outer-context",
                MDC.get(CorrelationId.MDC_KEY)
        );
    }
}
