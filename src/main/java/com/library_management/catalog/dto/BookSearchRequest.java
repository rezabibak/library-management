package com.library_management.catalog.dto;

import jakarta.validation.constraints.Size;

public record BookSearchRequest(
        @Size(max = 255)
        String title,

        @Size(max = 255)
        String author,

        @Size(max = 100)
        String category,

        Boolean available
) {
}
