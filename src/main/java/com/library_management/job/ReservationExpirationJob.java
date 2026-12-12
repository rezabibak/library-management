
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
public class ReservationExpirationJob {

    private final MaintenanceJobService maintenanceJobService;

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

        try {

            JobExecutionResult result =
                    maintenanceJobService
                            .processExpiredReservations();

            long durationMs =
                    (System.nanoTime() - startedAt)
                            / 1_000_000;

            if (result.processed() > 0) {

                log.info(
                        "Reservation expiration job completed: "
                                + "processed={}, updated={}, "
                                + "skipped={}, failed={}, durationMs={}",
                        result.processed(),
                        result.updated(),
                        result.skipped(),
                        result.failed(),
                        durationMs
                );

            } else {

                log.debug(
                        "No expired reservations found"
                );
            }

        } catch (RuntimeException exception) {

            log.error(
                    "Reservation expiration job execution failed",
                    exception
            );

            throw exception;
        }
    }

}
