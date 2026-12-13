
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
public class ReservationExpirationJob {

    private final MaintenanceJobService maintenanceJobService;
    private final MaintenanceMetrics maintenanceMetrics;

    /**
     * Releases expired reservations and redistributes
     * their copies to the next users in the FIFO queue.
     */
    @Scheduled(
            fixedDelayString =
                    "${app.jobs.reservation-expiration.fixed-delay}"
    )
    @SchedulerLock(
            name = "reservation-expiration-job",
            lockAtMostFor = "PT5M",
            lockAtLeastFor = "PT25S"
    )
    public void execute() {

        LockAssert.assertLocked();

        // Group all expiration-related events under one ID.
        JobCorrelationContext.run(
                "reservation-expiration-job",
                this::executeInternal
        );
    }



    private void executeInternal() {

        long startedAt = System.nanoTime();

        log.debug("Reservation expiration job started");

        JobExecutionResult result;

        try {

            result = maintenanceJobService
                    .processExpiredReservations();

        } catch (RuntimeException exception) {

            Duration duration = Duration.ofNanos(
                    System.nanoTime() - startedAt
            );

            maintenanceMetrics.recordFailure(
                    "reservation-expiration-job",
                    duration
            );

            log.error(
                    "Reservation expiration job execution failed",
                    exception
            );

            throw exception;
        }

        Duration duration = Duration.ofNanos(
                System.nanoTime() - startedAt
        );

        // Track executions even when there are no expired
        // reservations so job activity remains observable.
        maintenanceMetrics.recordCompletion(
                "reservation-expiration-job",
                result,
                duration
        );

        if (result.processed() > 0) {

            log.info(
                    "Reservation expiration job completed: "
                            + "processed={}, updated={}, "
                            + "skipped={}, failed={}, durationMs={}",
                    result.processed(),
                    result.updated(),
                    result.skipped(),
                    result.failed(),
                    duration.toMillis()
            );

        } else {

            log.debug("No expired reservations found");
        }
    }


}
