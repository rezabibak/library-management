package com.library_management.loan.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record LibrarianBorrowRequest(

        @NotNull
        @Positive
        Long userId,

        @NotNull
        @Positive
        Long bookId

) {}