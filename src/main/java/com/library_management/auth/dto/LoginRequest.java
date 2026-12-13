package com.library_management.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @Schema(
                description = "Library member username",
                example = "admin"
        )
        @NotNull
        @Size(max = 100)
        String username,

        @Schema(
                description = "Account password",
                format = "password",
                example = "your-password"
        )
        @NotNull
        @Size(max = 72)
        String password
) {
}
