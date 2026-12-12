
package com.library_management.common.idempotency;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class IdempotencyRepository {

    private final JdbcTemplate jdbcTemplate;

    public boolean tryInsert(
            String actor,
            IdempotencyOperation operation,
            String key,
            String requestHash) {

        int inserted = jdbcTemplate.update(
                """
                        INSERT INTO idempotency_records (
                            actor,
                            operation,
                            idempotency_key,
                            request_hash
                        )
                        VALUES (?, ?, ?, ?)
                        ON CONFLICT (
                            actor,
                            operation,
                            idempotency_key
                        )
                        DO NOTHING
                        """,
                actor,
                operation.name(),
                key,
                requestHash
        );

        return inserted == 1;
    }

    public Optional<IdempotencyRecord> find(
            String actor,
            IdempotencyOperation operation,
            String key) {

        return jdbcTemplate.query(
                """
                        SELECT id,
                               request_hash,
                               response_status,
                               response_body
                        FROM idempotency_records
                        WHERE actor = ?
                          AND operation = ?
                          AND idempotency_key = ?
                        """,
                (rs, rowNum) ->
                        new IdempotencyRecord(
                                rs.getLong("id"),
                                rs.getString("request_hash"),
                                rs.getObject(
                                        "response_status",
                                        Integer.class
                                ),
                                rs.getString("response_body")
                        ),
                actor,
                operation.name(),
                key
        ).stream().findFirst();
    }

    public void complete(
            Long id,
            int status,
            String body) {

        int updated = jdbcTemplate.update(
                """
                        UPDATE idempotency_records
                        SET response_status = ?,
                            response_body = ?,
                            completed_at = CURRENT_TIMESTAMP
                        WHERE id = ?
                          AND completed_at IS NULL
                        """,
                status,
                body,
                id
        );

        if (updated != 1) {

            throw new IllegalStateException(
                    "Failed to complete idempotency record"
            );
        }
    }
}
