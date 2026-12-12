package com.library_management.job;

/**
 * Summarizes the outcome of a maintenance job execution.
 */
public record JobExecutionResult(

        long processed,

        long updated,

        long skipped,

        long failed

) {}