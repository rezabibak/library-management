package com.library_management.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record CreateBookRequest(
        @NotBlank
        @Size(max = 255)
        String title,

        @NotBlank
        @Size(max = 255)
        String author,

        @NotBlank
        @Size(max = 100)
        String category,

        @NotBlank
        @Size(max = 32)
        String isbn,

        @NotNull
        @PositiveOrZero
        Integer totalCopies
) {
}
