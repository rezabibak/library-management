package com.library_management.user.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateStatusRequest(
        @NotNull
        Boolean enabled
) {
}
