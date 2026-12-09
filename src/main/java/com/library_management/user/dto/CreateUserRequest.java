package com.library_management.user.dto;

import com.library_management.user.entity.Role;
import jakarta.validation.constraints.*;

public record CreateUserRequest(@NotNull
                                @Size(min = 3, max = 100)
                                String username,

                                @NotNull
                                @Email
                                @Size(max = 255)
                                String email,

                                @NotNull
                                @Size(min = 8, max = 27)
                                String password,

                                @NotNull
                                Role role)
{ }

