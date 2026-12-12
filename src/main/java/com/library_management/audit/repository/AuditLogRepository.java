
package com.library_management.audit.repository;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AuditLogRepository {

    private final JdbcTemplate jdbcTemplate;

    public void insert(
            String actor,
            String actorType,
            AuditAction action,
            AuditResourceType resourceType,
            Long resourceId,
            String details,
            String correlationId) {

        // Write the audit entry using the current
        // business transaction's database connection.
        int inserted = jdbcTemplate.update(
                """
                        INSERT INTO audit_logs (
                            actor,
                            actor_type,
                            action,
                            resource_type,
                            resource_id,
                            details,
                            correlation_id
                        )
                        VALUES (
                            ?, ?, ?, ?, ?,
                            CAST(? AS JSONB),
                            ?
                        )
                        """,
                actor,
                actorType,
                action.name(),
                resourceType.name(),
                resourceId,
                details,
                correlationId
        );

        if (inserted != 1) {

            throw new IllegalStateException(
                    "Failed to persist audit log"
            );
        }
    }
}
