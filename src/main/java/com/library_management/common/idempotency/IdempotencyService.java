
package com.library_management.common.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.common.exception.ConflictException;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final IdempotencyRepository repository;

    private final ObjectMapper objectMapper;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public <T> IdempotencyResult execute(
            String actor,
            IdempotencyOperation operation,
            String key,
            Object request,
            int successStatus,
            Supplier<T> action) {

        validateKey(key);

        if (successStatus < 200 || successStatus > 299) {

            throw new IllegalArgumentException(
                    "Invalid success status"
            );
        }

        String requestHash = hashRequest(request);

        boolean inserted = repository.tryInsert(
                actor,
                operation,
                key,
                requestHash
        );

        IdempotencyRecord record = repository.find(
                actor,
                operation,
                key
        ).orElseThrow(() ->
                new IllegalStateException(
                        "Idempotency record not found"
                )
        );

        if (!inserted) {

            return replay(record, requestHash);
        }

        // Execute actual business operation.
        T result = action.get();

        // Serialize response before transaction commits.
        String responseBody = serialize(result);

        // Persist original response.
        repository.complete(
                record.id(),
                successStatus,
                responseBody
        );

        return new IdempotencyResult(
                successStatus,
                responseBody,
                false
        );
    }

    private IdempotencyResult replay(
            IdempotencyRecord record,
            String requestHash) {

        if (!record.requestHash().equals(requestHash)) {

            throw new ConflictException(
                    "Idempotency key was already used "
                            + "with a different request"
            );
        }

        if (!record.isCompleted()) {

            throw new ConflictException(
                    "Idempotent request is not completed"
            );
        }

        return new IdempotencyResult(
                record.responseStatus(),
                record.responseBody(),
                true
        );
    }

    private void validateKey(String key) {

        if (key == null
                || !key.matches("[A-Za-z0-9._:-]{1,128}")) {

            throw new IllegalArgumentException(
                    "Invalid Idempotency-Key"
            );
        }
    }

    private String hashRequest(Object request) {

        try {

            byte[] json = objectMapper
                    .writeValueAsBytes(request);

            byte[] digest = MessageDigest
                    .getInstance("SHA-256")
                    .digest(json);

            return HexFormat.of().formatHex(digest);

        } catch (
                JsonProcessingException
                | NoSuchAlgorithmException exception
        ) {

            throw new IllegalStateException(
                    "Failed to hash request",
                    exception
            );
        }
    }

    private String serialize(Object value) {

        try {

            return objectMapper.writeValueAsString(value);

        } catch (JsonProcessingException exception) {

            throw new IllegalStateException(
                    "Failed to serialize response",
                    exception
            );
        }
    }
}
