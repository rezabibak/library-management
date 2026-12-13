
package com.library_management.common.metrics;

import com.library_management.job.JobExecutionResult;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@RequiredArgsConstructor
public class MaintenanceMetrics {

    private final MeterRegistry meterRegistry;

    public void recordCompletion(
            String jobName,
            JobExecutionResult result,
            Duration duration) {

        // Distinguish fully successful executions from
        // executions containing individual record failures.
        String outcome = result.failed() > 0
                ? "partial_failure"
                : "success";

        recordExecution(
                jobName,
                outcome,
                duration
        );

        incrementRecords(
                jobName,
                "processed",
                result.processed()
        );

        incrementRecords(
                jobName,
                "updated",
                result.updated()
        );

        incrementRecords(
                jobName,
                "skipped",
                result.skipped()
        );

        incrementRecords(
                jobName,
                "failed",
                result.failed()
        );
    }

    public void recordFailure(
            String jobName,
            Duration duration) {

        // Record failures that prevent a job from
        // completing its normal batch processing.
        recordExecution(
                jobName,
                "failure",
                duration
        );
    }

    private void recordExecution(
            String jobName,
            String outcome,
            Duration duration) {

        meterRegistry.counter(
                "library.jobs.executions",
                "job", jobName,
                "outcome", outcome
        ).increment();

        // Timers track execution count and elapsed time.
        meterRegistry.timer(
                "library.jobs.duration",
                "job", jobName,
                "outcome", outcome
        ).record(duration);
    }

    private void incrementRecords(
            String jobName,
            String outcome,
            long count) {

        meterRegistry.counter(
                "library.jobs.records",
                "job", jobName,
                "outcome", outcome
        ).increment(count);
    }
}
