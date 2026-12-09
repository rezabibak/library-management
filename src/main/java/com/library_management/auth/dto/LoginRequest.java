package com.library_management.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotNull
        @Size(max = 100)
        String username,

        @NotNull
        @Size(max = 72)
        String password
) {
}
