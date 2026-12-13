
package com.library_management.common.metrics;

import com.library_management.job.JobExecutionResult;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class MaintenanceMetricsTest {

    private SimpleMeterRegistry registry;

    private MaintenanceMetrics maintenanceMetrics;

    @BeforeEach
    void setUp() {

        // Use an in-memory registry to verify real
        // metric behavior without external infrastructure.
        registry = new SimpleMeterRegistry();

        maintenanceMetrics =
                new MaintenanceMetrics(registry);
    }

    @AfterEach
    void tearDown() {

        registry.close();
    }

    @Test
    void shouldRecordSuccessfulJobExecution() {

        var result = new JobExecutionResult(
                10,
                8,
                2,
                0
        );

        maintenanceMetrics.recordCompletion(
                "overdue-fine-job",
                result,
                Duration.ofMillis(150)
        );

        double executions = registry
                .get("library.jobs.executions")
                .tags(
                        "job", "overdue-fine-job",
                        "outcome", "success"
                )
                .counter()
                .count();

        assertEquals(1.0, executions);

        assertEquals(
                10.0,
                recordCount(
                        "overdue-fine-job",
                        "processed"
                )
        );

        assertEquals(
                8.0,
                recordCount(
                        "overdue-fine-job",
                        "updated"
                )
        );

        assertEquals(
                2.0,
                recordCount(
                        "overdue-fine-job",
                        "skipped"
                )
        );
    }

    @Test
    void shouldRecordPartialJobFailure() {

        var result = new JobExecutionResult(
                10,
                7,
                1,
                2
        );

        maintenanceMetrics.recordCompletion(
                "overdue-fine-job",
                result,
                Duration.ofMillis(200)
        );

        // A completed batch can still contain
        // failed individual record operations.
        double executions = registry
                .get("library.jobs.executions")
                .tags(
                        "job", "overdue-fine-job",
                        "outcome", "partial_failure"
                )
                .counter()
                .count();

        assertEquals(1.0, executions);

        assertEquals(
                2.0,
                recordCount(
                        "overdue-fine-job",
                        "failed"
                )
        );
    }

    @Test
    void shouldRecordCompleteJobFailure() {

        maintenanceMetrics.recordFailure(
                "reservation-expiration-job",
                Duration.ofMillis(80)
        );

        double executions = registry
                .get("library.jobs.executions")
                .tags(
                        "job", "reservation-expiration-job",
                        "outcome", "failure"
                )
                .counter()
                .count();

        assertEquals(1.0, executions);
    }

    @Test
    void shouldRecordJobExecutionDuration() {

        var result = new JobExecutionResult(
                5,
                5,
                0,
                0
        );

        maintenanceMetrics.recordCompletion(
                "overdue-fine-job",
                result,
                Duration.ofMillis(250)
        );

        var timer = registry
                .get("library.jobs.duration")
                .tags(
                        "job", "overdue-fine-job",
                        "outcome", "success"
                )
                .timer();

        assertEquals(1L, timer.count());

        assertEquals(
                250.0,
                timer.totalTime(
                        TimeUnit.MILLISECONDS
                ),
                0.001
        );
    }

    @Test
    void shouldAccumulateMetricsAcrossExecutions() {

        // Counters must accumulate rather than being
        // overwritten after every job execution.
        var result = new JobExecutionResult(
                5,
                4,
                1,
                0
        );

        maintenanceMetrics.recordCompletion(
                "overdue-fine-job",
                result,
                Duration.ofMillis(100)
        );

        maintenanceMetrics.recordCompletion(
                "overdue-fine-job",
                result,
                Duration.ofMillis(120)
        );

        assertEquals(
                10.0,
                recordCount(
                        "overdue-fine-job",
                        "processed"
                )
        );

        assertEquals(
                8.0,
                recordCount(
                        "overdue-fine-job",
                        "updated"
                )
        );

        assertEquals(
                2.0,
                registry.get("library.jobs.executions")
                        .tags(
                                "job", "overdue-fine-job",
                                "outcome", "success"
                        )
                        .counter()
                        .count()
        );
    }

    private double recordCount(
            String jobName,
            String outcome) {

        return registry
                .get("library.jobs.records")
                .tags(
                        "job", jobName,
                        "outcome", outcome
                )
                .counter()
                .count();
    }
}
