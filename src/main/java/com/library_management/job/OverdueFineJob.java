
package com.library_management.job;

import com.library_management.common.logging.JobCorrelationContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import net.javacrumbs.shedlock.core.LockAssert;

import net.javacrumbs.shedlock.spring.annotation
        .SchedulerLock;

import org.springframework.boot.autoconfigure.condition
        .ConditionalOnProperty;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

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

        try {

            JobExecutionResult result =
                    maintenanceJobService
                            .processOverdueFines();

            long durationMs =
                    (System.nanoTime() - startedAt)
                            / 1_000_000;

            log.info(
                    "Overdue fine job completed: "
                            + "processed={}, updated={}, "
                            + "skipped={}, failed={}, durationMs={}",
                    result.processed(),
                    result.updated(),
                    result.skipped(),
                    result.failed(),
                    durationMs
            );

        } catch (RuntimeException exception) {

            log.error(
                    "Overdue fine job execution failed",
                    exception
            );

            throw exception;
        }
    }

}
