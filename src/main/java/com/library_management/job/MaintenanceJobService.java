
package com.library_management.job;

import com.library_management.common.time.DatabaseClock;

import com.library_management.fine.service.OverdueFineService;

import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;

import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationExpirationService;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.function.LongFunction;

@Slf4j
@Service
public class MaintenanceJobService {

    private final LoanRepository loanRepository;

    private final ReservationRepository reservationRepository;

    private final OverdueFineService overdueFineService;

    private final ReservationExpirationService expirationService;

    private final DatabaseClock databaseClock;

    private final int batchSize;

    public MaintenanceJobService(

            LoanRepository loanRepository,

            ReservationRepository reservationRepository,

            OverdueFineService overdueFineService,

            ReservationExpirationService expirationService,

            DatabaseClock databaseClock,

            @Value("${app.jobs.batch-size:100}")
            int batchSize) {

        if (batchSize < 1 || batchSize > 1000) {

            throw new IllegalArgumentException(
                    "Job batch size must be between 1 and 1000"
            );
        }

        this.loanRepository = loanRepository;

        this.reservationRepository =
                reservationRepository;

        this.overdueFineService =
                overdueFineService;

        this.expirationService =
                expirationService;

        this.databaseClock = databaseClock;

        this.batchSize = batchSize;
    }

    public JobExecutionResult processOverdueFines() {

        // Capture a fixed cutoff for candidate selection
        // throughout this job execution.
        Instant cutoff = databaseClock.now();

        return processInBatches(

                "overdue-fine-job",

                afterId ->
                        loanRepository
                                .findOverdueLoanIdsAfter(
                                        LoanStatus.ACTIVE,
                                        cutoff,
                                        afterId,
                                        PageRequest.of(
                                                0,
                                                batchSize
                                        )
                                ),

                overdueFineService::recalculateFine
        );
    }

    public JobExecutionResult processExpiredReservations() {

        Instant cutoff = databaseClock.now();

        return processInBatches(

                "reservation-expiration-job",

                afterId ->
                        reservationRepository
                                .findExpiredReservationIdsAfter(
                                        ReservationStatus.ALLOCATED,
                                        cutoff,
                                        afterId,
                                        PageRequest.of(
                                                0,
                                                batchSize
                                        )
                                ),

                expirationService::expireReservation
        );
    }

    /**
     * Processes records in bounded batches.
     *
     * Each record is handled by a separate transactional
     * service so one failed record does not roll back
     * the entire maintenance operation.
     */
    private JobExecutionResult processInBatches(

            String jobName,

            LongFunction<List<Long>> batchLoader,

            Function<Long, Boolean> processor) {

        long afterId = 0L;

        long processed = 0L;

        long updated = 0L;

        long skipped = 0L;

        long failed = 0L;

        while (true) {

            List<Long> ids =
                    batchLoader.apply(afterId);

            if (ids.isEmpty()) {

                break;
            }

            for (Long id : ids) {

                processed++;

                try {

                    // The processor rechecks the current state
                    // after acquiring database locks.
                    boolean changed =
                            processor.apply(id);

                    if (changed) {

                        updated++;

                    } else {

                        skipped++;
                    }

                } catch (RuntimeException exception) {

                    failed++;

                    // Continue with the remaining records.
                    // Failed items can be retried in a later run.
                    log.error(
                            "Job {} failed for recordId={}",
                            jobName,
                            id,
                            exception
                    );
                }
            }

            // Advance the cursor even when an individual
            // record fails to avoid an infinite retry loop.
            afterId = ids.getLast();

            if (ids.size() < batchSize) {

                break;
            }
        }

        return new JobExecutionResult(
                processed,
                updated,
                skipped,
                failed
        );
    }
}
