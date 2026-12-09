package com.library_management.catalog.dto;

import java.time.Instant;

public record BookResponse(

        Long id,

        String title,

        String author,

        String category,

        String isbn,

        int totalCopies,

        int availableCopies,

        boolean available,

        Instant createdAt,

        Instant updatedAt

) {}