
package com.library_management.common.logging;

import org.slf4j.MDC;

import java.util.UUID;

public final class JobCorrelationContext {

    private JobCorrelationContext() {
    }

    public static void run(
            String jobName,
            Runnable operation) {

        String previousId =
                MDC.get(CorrelationId.MDC_KEY);

        // Assign one identifier to the entire job execution
        // so all related logs and audit events can be traced.
        String correlationId =
                jobName + "-" + UUID.randomUUID();

        MDC.put(
                CorrelationId.MDC_KEY,
                correlationId
        );

        try {

            operation.run();

        } finally {

            // Scheduler threads are reused just like
            // servlet container threads.
            if (previousId == null) {

                MDC.remove(
                        CorrelationId.MDC_KEY
                );

            } else {

                MDC.put(
                        CorrelationId.MDC_KEY,
                        previousId
                );
            }
        }
    }
}
