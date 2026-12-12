
package com.library_management.audit.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.repository.AuditLogRepository;

import com.library_management.common.logging.CorrelationId;
import lombok.RequiredArgsConstructor;

import org.slf4j.MDC;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    private final AuditActorResolver actorResolver;

    private final ObjectMapper objectMapper;

    /**
     * Records an operation performed by the currently
     * authenticated user or an internal system process.
     */
    public void record(
            AuditAction action,
            AuditResourceType resourceType,
            Long resourceId,
            Map<String, ?> details) {

        persist(
                actorResolver.resolve(),
                action,
                resourceType,
                resourceId,
                details
        );
    }

    /**
     * Records an automatic state transition performed
     * by the application rather than directly by a user.
     */
    public void recordSystem(
            AuditAction action,
            AuditResourceType resourceType,
            Long resourceId,
            Map<String, ?> details) {

        var initiator = actorResolver.resolve();

        Map<String, Object> enrichedDetails =
                new HashMap<>();

        enrichedDetails.putAll(details);

        // Preserve the initiating user when an automatic
        // operation is triggered by an HTTP request.
        if ("USER".equals(initiator.type())) {

            enrichedDetails.put(
                    "initiatedBy",
                    initiator.name()
            );
        }

        persist(
                actorResolver.systemActor(),
                action,
                resourceType,
                resourceId,
                enrichedDetails
        );
    }

    private void persist(
            AuditActorResolver.AuditActor actor,
            AuditAction action,
            AuditResourceType resourceType,
            Long resourceId,
            Map<String, ?> details) {

        Objects.requireNonNull(action);
        Objects.requireNonNull(resourceType);
        Objects.requireNonNull(resourceId);
        Objects.requireNonNull(details);

        String serializedDetails =
                serialize(details);

        // Associate the audit event with the originating HTTP request.
        String correlationId =
                MDC.get(CorrelationId.MDC_KEY);

        auditLogRepository.insert(
                actor.name(),
                actor.type(),
                action,
                resourceType,
                resourceId,
                serializedDetails,
                correlationId
        );
    }

    private String serialize(
            Map<String, ?> details) {

        try {

            return objectMapper
                    .writeValueAsString(details);

        } catch (JsonProcessingException exception) {

            // Do not silently lose the audit history.
            // Roll back the associated business operation.
            throw new IllegalStateException(
                    "Failed to serialize audit details",
                    exception
            );
        }
    }
}
