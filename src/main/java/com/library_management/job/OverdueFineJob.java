
package com.library_management.job;

import com.library_management.common.logging.JobCorrelationContext;
import com.library_management.common.metrics.MaintenanceMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import net.javacrumbs.shedlock.core.LockAssert;

import net.javacrumbs.shedlock.spring.annotation
        .SchedulerLock;

import org.springframework.boot.autoconfigure.condition
        .ConditionalOnProperty;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "app.jobs.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class OverdueFineJob {

    private final MaintenanceJobService maintenanceJobService;
    private final MaintenanceMetrics maintenanceMetrics;

    /**
     * Recalculates outstanding fines once per day.
     * ShedLock prevents overlapping job executions
     * across application instances while the lock is valid.
     */
    @Scheduled(
            cron = "${app.jobs.overdue-fine.cron}",
            zone = "UTC"
    )
    @SchedulerLock(
            name = "overdue-fine-job",
            lockAtMostFor = "PT30M",
            lockAtLeastFor = "PT5M"
    )
    public void execute() {

        LockAssert.assertLocked();

        // Keep all processing inside the distributed lock.
        JobCorrelationContext.run(
                "overdue-fine-job",
                this::executeInternal
        );
    }



    private void executeInternal() {

        long startedAt = System.nanoTime();

        log.info("Overdue fine job started");

        JobExecutionResult result;

        try {

            result = maintenanceJobService
                    .processOverdueFines();

        } catch (RuntimeException exception) {

            Duration duration = Duration.ofNanos(
                    System.nanoTime() - startedAt
            );

            maintenanceMetrics.recordFailure(
                    "overdue-fine-job",
                    duration
            );

            log.error(
                    "Overdue fine job execution failed",
                    exception
            );

            throw exception;
        }

        Duration duration = Duration.ofNanos(
                System.nanoTime() - startedAt
        );

        // Publish metrics after the business operations
        // have completed their individual transactions.
        maintenanceMetrics.recordCompletion(
                "overdue-fine-job",
                result,
                duration
        );

        log.info(
                "Overdue fine job completed: "
                        + "processed={}, updated={}, "
                        + "skipped={}, failed={}, durationMs={}",
                result.processed(),
                result.updated(),
                result.skipped(),
                result.failed(),
                duration.toMillis()
        );
    }


}
