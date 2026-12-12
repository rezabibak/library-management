package com.library_management.common.idempotency;

public record IdempotencyResult(

        int status,

        String body,

        boolean replayed

) {}