
package com.library_management.common.openapi;

import com.library_management.common.config.OpenApiConfig;
import com.library_management.common.logging.CorrelationId;

import io.swagger.v3.core.converter.ModelConverters;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;

import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;

import io.swagger.v3.oas.models.parameters.Parameter;

import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;

import io.swagger.v3.oas.models.security.SecurityRequirement;

import org.springdoc.core.customizers.OpenApiCustomizer;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ApiDocumentationCustomizer
        implements OpenApiCustomizer {

    private static final String PROBLEM_SCHEMA =
            "#/components/schemas/ApiProblem";

    @Override
    public void customise(OpenAPI openAPI) {

        // Register the shared error schema once so
        // every operation can reference the same model.
        ModelConverters.getInstance()
                .read(ApiProblem.class)
                .forEach((name, schema) ->
                        openAPI.getComponents()
                                .addSchemas(name, schema)
                );

        if (openAPI.getPaths() == null) {
            return;
        }

        openAPI.getPaths().forEach((path, pathItem) ->

                pathItem.readOperationsMap()
                        .forEach((method, operation) -> {

                            boolean publicEndpoint =
                                    isPublicEndpoint(path);

                            documentSecurity(
                                    operation,
                                    publicEndpoint
                            );

                            documentCommonErrors(
                                    operation,
                                    path,
                                    publicEndpoint
                            );

                            documentCorrelationId(operation);

                            if (isIdempotentOperation(
                                    path,
                                    method.name())) {

                                documentIdempotency(operation);
                            }

                            documentResponseHeaders(operation);
                        })
        );
    }

    private boolean isPublicEndpoint(String path) {

        // Keep login and refresh accessible without
        // an existing access token.
        return "/api/v1/auth/login".equals(path)
                || "/api/v1/auth/refresh".equals(path);
    }

    private void documentSecurity(
            Operation operation,
            boolean publicEndpoint) {

        if (publicEndpoint) {

            operation.setSecurity(List.of());

        } else {

            operation.setSecurity(
                    List.of(
                            new SecurityRequirement()
                                    .addList(
                                            OpenApiConfig.BEARER_AUTH
                                    )
                    )
            );
        }
    }

    private void documentCommonErrors(
            Operation operation,
            String path,
            boolean publicEndpoint) {

        if (operation.getResponses() == null) {

            operation.setResponses(
                    new ApiResponses()
            );
        }

        addProblem(
                operation,
                "400",
                "Invalid request or validation failure"
        );

        addProblem(
                operation,
                "401",
                "Missing or invalid authentication credentials"
        );

        if (!publicEndpoint) {

            addProblem(
                    operation,
                    "403",
                    "Insufficient permissions"
            );
        }

        // Document errors relevant to resource identifiers.
        if (path.contains("{")) {

            addProblem(
                    operation,
                    "404",
                    "Requested resource was not found"
            );
        }

        addProblem(
                operation,
                "500",
                "Unexpected internal server error"
        );
    }

    private void documentCorrelationId(
            Operation operation) {

        Parameter correlationHeader =
                new Parameter()
                        .name(CorrelationId.HEADER_NAME)
                        .in("header")
                        .required(false)
                        .description("""
                                Optional request tracing identifier.
                                A new UUID is generated when this header
                                is missing or invalid.
                                """)
                        .schema(
                                new StringSchema()
                                        .maxLength(100)
                                        .pattern(
                                                "[A-Za-z0-9._-]{1,100}"
                                        )
                        )
                        .example("library-request-001");

        addParameterIfMissing(
                operation,
                correlationHeader
        );
    }

    private boolean isIdempotentOperation(
            String path,
            String method) {

        if (!"POST".equals(method)) {
            return false;
        }

        return "/api/v1/loans".equals(path)

                || "/api/v1/librarian/loans".equals(path)

                || (
                path.startsWith(
                        "/api/v1/librarian/fines/"
                )
                        && path.endsWith("/pay")
        );
    }

    private void documentIdempotency(
            Operation operation) {

        Parameter idempotencyHeader =
                new Parameter()
                        .name("Idempotency-Key")
                        .in("header")
                        .required(true)
                        .description("""
                                Unique key scoped to the authenticated
                                actor and operation.

                                Reuse the same key and payload to replay
                                a previously successful response.

                                Failed operations may be retried.
                                """)
                        .schema(
                                new StringSchema()
                                        .maxLength(128)
                                        .pattern(
                                                "[A-Za-z0-9._:-]{1,128}"
                                        )
                        )
                        .example("borrow-request-001");

        addParameterIfMissing(
                operation,
                idempotencyHeader
        );

        addProblem(
                operation,
                "409",
                "Resource conflict or idempotency key conflict"
        );

        operation.getResponses()
                .forEach((status, response) -> {

                    if (status.startsWith("2")) {

                        response.addHeaderObject(
                                "Idempotency-Replayed",

                                new Header()
                                        .description("""
                                                True when the response
                                                is replayed from a previous
                                                successful request.
                                                """)
                                        .schema(
                                                new Schema<Boolean>()
                                                        .type("boolean")
                                        )
                        );
                    }
                });
    }

    private void documentResponseHeaders(
            Operation operation) {

        operation.getResponses()
                .values()
                .forEach(response ->

                        response.addHeaderObject(
                                CorrelationId.HEADER_NAME,

                                new Header()
                                        .description(
                                                "Request tracing identifier"
                                        )
                                        .schema(
                                                new StringSchema()
                                        )
                        )
                );
    }

    private void addParameterIfMissing(
            Operation operation,
            Parameter parameter) {

        boolean alreadyExists =
                operation.getParameters() != null

                        && operation.getParameters()
                        .stream()
                        .anyMatch(existing ->
                                parameter.getName()
                                        .equalsIgnoreCase(
                                                existing.getName()
                                        )

                                        && parameter.getIn()
                                        .equals(existing.getIn())
                        );

        // Springdoc may already detect @RequestHeader.
        // Enrich the detected parameter instead of duplicating it.
        if (alreadyExists) {

            operation.getParameters()
                    .stream()
                    .filter(existing ->
                            parameter.getName()
                                    .equalsIgnoreCase(
                                            existing.getName()
                                    )

                                    && parameter.getIn()
                                    .equals(existing.getIn())
                    )
                    .findFirst()
                    .ifPresent(existing -> {

                        existing.setDescription(
                                parameter.getDescription()
                        );

                        existing.setRequired(
                                parameter.getRequired()
                        );

                        existing.setSchema(
                                parameter.getSchema()
                        );

                        existing.setExample(
                                parameter.getExample()
                        );
                    });

        } else {

            operation.addParametersItem(parameter);
        }
    }

    private void addProblem(
            Operation operation,
            String status,
            String description) {

        ApiResponse response =
                operation.getResponses().get(status);

        if (response == null) {

            response = new ApiResponse()
                    .description(description);

            operation.getResponses()
                    .addApiResponse(status, response);
        }

        // Reference the shared Problem Details schema
        // instead of generating a separate error DTO.
        response.setContent(
                new Content()
                        .addMediaType(
                                "application/problem+json",

                                new MediaType()
                                        .schema(
                                                new Schema<>()
                                                        .$ref(PROBLEM_SCHEMA)
                                        )
                        )
        );
    }
}
