package com.library_management.common.idempotency;

public record IdempotencyRecord(

        Long id,

        String requestHash,

        Integer responseStatus,

        String responseBody

) {

    public boolean isCompleted() {

        return responseStatus != null
                && responseBody != null;
    }
}