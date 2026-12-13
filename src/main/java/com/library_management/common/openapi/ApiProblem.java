
package com.library_management.common.openapi;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Documents the standard Problem Details response.
 * This record is used only for OpenAPI documentation.
 */
@Schema(
        name = "ApiProblem",
        description = "Standard API error response"
)
public record ApiProblem(

        @Schema(example = "about:blank")
        String type,

        @Schema(example = "Business rule violation")
        String title,

        @Schema(example = "422")
        int status,

        @Schema(example = "User has unpaid fines")
        String detail,

        @Schema(example = "/api/v1/loans")
        String instance,

        @Schema(example = "borrow-request-001")
        String correlationId,

        @Schema(
                description = "Field validation errors, when applicable"
        )
        Map<String, String> errors

) {}
