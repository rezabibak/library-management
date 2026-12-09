package com.library_management.user.dto;

import com.library_management.user.entity.Role;
import jakarta.validation.constraints.NotNull;

public record UpdateRoleRequest(
        @NotNull
        Role role
) {
}