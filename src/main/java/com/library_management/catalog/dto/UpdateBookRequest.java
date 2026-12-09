package com.library_management.catalog.dto;

import jakarta.validation.constraints.*;

public record UpdateBookRequest(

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

) {}